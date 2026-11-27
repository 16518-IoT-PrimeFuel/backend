package com.primefuel.fulltank.platform.iam;

import com.primefuel.fulltank.platform.RucFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.atomic.AtomicInteger;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ROLE_OPERATOR is only created by a provider for its own driver; public sign-up must never grant it, alone or
 * combined with another role, and a rejected attempt must leave nothing behind.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:operator_signup;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "authorization.jwt.secret=0123456789abcdef0123456789abcdef"
})
@AutoConfigureMockMvc
class OperatorRoleSignUpTest {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JavaMailSender mailSender;

    private static String body(String username, String ruc, String roles) {
        return """
                {"username":"%s","password":"StrongPass1!","roles":%s,
                 "providerCompany":{"name":"Signup Operator SAC","ruc":"%s",
                 "address":"Lima","phone":"999111226","fuelTypesOffered":["DIESEL"]}}
                """.formatted(username, roles, ruc);
    }

    private void signUp(String body, int expectedStatus) throws Exception {
        mockMvc.perform(post("/api/authentication/sign-up")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void signUpRejectsRoleOperatorAloneOrCombinedAndPersistsNothing() throws Exception {
        int n = SEQUENCE.incrementAndGet();
        var username = "operator-signup-" + n + "@example.test";
        var ruc = RucFixtures.sequenced("211", n);

        signUp(body(username, ruc, "[\"ROLE_OPERATOR\"]"), 400);
        signUp(body(username, ruc, "[\"ROLE_PROVIDER\",\"ROLE_OPERATOR\"]"), 400);
        signUp(body(username, ruc, "[\"ROLE_BUYER\",\"ROLE_OPERATOR\"]"), 400);

        // Control: the very same payload is valid as a provider, so the role was the only reason for the 400s
        // and the rejected attempts consumed neither the username nor the RUC.
        signUp(body(username, ruc, "[\"ROLE_PROVIDER\"]"), 201);
    }
}
