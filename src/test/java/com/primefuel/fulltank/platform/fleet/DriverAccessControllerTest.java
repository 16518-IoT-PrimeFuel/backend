package com.primefuel.fulltank.platform.fleet;

import com.primefuel.fulltank.platform.RucFixtures;
import com.primefuel.fulltank.platform.iam.application.queryservices.MembershipQueryService;
import com.primefuel.fulltank.platform.iam.domain.model.queries.GetMembershipsByUserIdQuery;
import com.primefuel.fulltank.platform.iam.infrastructure.authorization.sfs.model.UserDetailsImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /api/drivers/{driverId}/access: the provider that owns a driver gives it a ROLE_OPERATOR account, linked
 * through Driver.userId, with the provider's id and no organization membership.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:driver_access;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "authorization.jwt.secret=0123456789abcdef0123456789abcdef"
})
@AutoConfigureMockMvc
class DriverAccessControllerTest {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MembershipQueryService membershipQueryService;

    @MockitoBean
    private JavaMailSender mailSender;

    @Test
    void theOwnerGivesADriverAnOperatorAccountThatCanSignInWithoutMemberships() throws Exception {
        long providerId = signUpProvider();
        var provider = authFor(providerId);
        long driverId = createDriver(provider);
        var username = "operator-" + SEQUENCE.incrementAndGet() + "@example.test";

        var response = mockMvc.perform(grant(driverId, provider, username, "Secret123"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(driverId))
                .andExpect(jsonPath("$.providerId").value(providerId))
                .andExpect(jsonPath("$.userId").isNumber())
                .andReturn().getResponse().getContentAsString();
        long userId = objectMapper.readTree(response).get("userId").asLong();

        mockMvc.perform(get("/api/drivers/{id}", driverId).with(provider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId));
        mockMvc.perform(post("/api/authentication/sign-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"%s\",\"password\":\"Secret123\"}".formatted(username)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.providerId").value(providerId))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_OPERATOR"))
                .andExpect(jsonPath("$.token").isNotEmpty());
        // No membership: the provider's organization notifications never fan out to the operator.
        assertThat(membershipQueryService.handle(new GetMembershipsByUserIdQuery(userId))).isEmpty();
    }

    @Test
    void invalidCredentialsAreRejectedWith400AndLeaveTheDriverWithoutAccess() throws Exception {
        long providerId = signUpProvider();
        var provider = authFor(providerId);
        long driverId = createDriver(provider);

        mockMvc.perform(grant(driverId, provider, "operator-short@example.test", "short"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(grant(driverId, provider, "  ", "Secret123"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/drivers/{id}/access", driverId).with(provider)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/drivers/{id}", driverId).with(provider))
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    @Test
    void thePasswordLimitIsSeventyTwoBytesNotCharacters() throws Exception {
        long providerId = signUpProvider();
        var provider = authFor(providerId);
        long first = createDriver(provider);
        long second = createDriver(provider);
        long third = createDriver(provider);

        // 37 accented letters = 37 characters but 74 bytes; 25 emojis = 25 characters but 100 bytes.
        mockMvc.perform(grant(first, provider, "operator-bytes-1@example.test", "ñ".repeat(37)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(grant(first, provider, "operator-bytes-2@example.test", "😀".repeat(25)))
                .andExpect(status().isBadRequest());
        // 36 accented letters = exactly 72 bytes: accepted, and the driver can sign in with it.
        mockMvc.perform(grant(second, provider, "operator-bytes-3@example.test", "ñ".repeat(36)))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/authentication/sign-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "username", "operator-bytes-3@example.test", "password", "ñ".repeat(36)))))
                .andExpect(status().isOk());
        // Eight characters is the minimum, counted in characters.
        mockMvc.perform(grant(third, provider, "operator-bytes-4@example.test", "😀".repeat(8)))
                .andExpect(status().isCreated());
        // The driver whose attempts were rejected still has no account.
        mockMvc.perform(get("/api/drivers/{id}", first).with(provider))
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    @Test
    void aForeignOrMissingDriverIsNotFound() throws Exception {
        long ownerId = signUpProvider();
        long otherId = signUpProvider();
        long driverId = createDriver(authFor(ownerId));

        mockMvc.perform(grant(driverId, authFor(otherId), "operator-foreign@example.test", "Secret123"))
                .andExpect(status().isNotFound());
        mockMvc.perform(grant(987654321L, authFor(ownerId), "operator-missing@example.test", "Secret123"))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyAProviderCanGrantAccess() throws Exception {
        long providerId = signUpProvider();
        long driverId = createDriver(authFor(providerId));
        var principal = new UserDetailsImpl(77L, "operator", "encoded", null, providerId,
                List.of(new SimpleGrantedAuthority("ROLE_OPERATOR")));
        var operator = SecurityMockMvcRequestPostProcessors.authentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        mockMvc.perform(grant(driverId, operator, "operator-self@example.test", "Secret123"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aDriverThatAlreadyHasAccessOrATakenUsernameIsAConflict() throws Exception {
        long providerId = signUpProvider();
        var provider = authFor(providerId);
        long first = createDriver(provider);
        long second = createDriver(provider);
        var username = "operator-dup-" + SEQUENCE.incrementAndGet() + "@example.test";

        mockMvc.perform(grant(first, provider, username, "Secret123")).andExpect(status().isCreated());
        // The driver already has an account, even with a different username.
        mockMvc.perform(grant(first, provider, "operator-other@example.test", "Secret123"))
                .andExpect(status().isConflict());
        // The username is taken by another account; the second driver stays without access.
        mockMvc.perform(grant(second, provider, username, "Secret123"))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/drivers/{id}", second).with(provider))
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    // ---- fixtures ---------------------------------------------------------------------------

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder grant(
            long driverId, RequestPostProcessor auth, String username, String password) {
        return post("/api/drivers/{id}/access", driverId).with(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password));
    }

    private long signUpProvider() throws Exception {
        int sequence = SEQUENCE.incrementAndGet();
        var response = mockMvc.perform(post("/api/authentication/sign-up")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"driver-access-%d@example.test","password":"StrongPass1!",
                                 "roles":["ROLE_PROVIDER"],
                                 "providerCompany":{"name":"Driver Access SAC","ruc":"%s",
                                 "address":"Lima","phone":"999111225","fuelTypesOffered":["DIESEL"]}}
                                """.formatted(sequence, RucFixtures.sequenced("210", sequence))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("providerId").asLong();
    }

    private long createDriver(RequestPostProcessor provider) throws Exception {
        var response = mockMvc.perform(post("/api/drivers").with(provider)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"Access","lastName":"Driver","licenseNumber":"ACC-%d",
                                 "phoneNumber":"999000111","email":"access-driver@example.test","status":"AVAILABLE"}
                                """.formatted(SEQUENCE.incrementAndGet())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private static RequestPostProcessor authFor(long providerId) {
        var principal = new UserDetailsImpl(providerId, "provider-" + providerId, "encoded", null, providerId,
                List.of(new SimpleGrantedAuthority("ROLE_PROVIDER")));
        var token = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        return SecurityMockMvcRequestPostProcessors.authentication(token);
    }
}
