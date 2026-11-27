package com.primefuel.fulltank.platform.fulfillment.interfaces.rest;

import com.primefuel.fulltank.platform.fleet.api.FleetCatalog;
import com.primefuel.fulltank.platform.fulfillment.application.queryservices.DeliveryQueryService;
import com.primefuel.fulltank.platform.fulfillment.domain.model.queries.GetDeliveriesByDriverQuery;
import com.primefuel.fulltank.platform.fulfillment.domain.model.queries.GetDeliveryByIdQuery;
import com.primefuel.fulltank.platform.fulfillment.interfaces.rest.resources.ProviderDeliveryResource;
import com.primefuel.fulltank.platform.fulfillment.interfaces.rest.transform.ProviderDeliveryResourceFromDomainAssembler;
import com.primefuel.fulltank.platform.iam.api.TenantAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Mis entregas: la vista del operario (conductor con ROLE_OPERATOR) de la app móvil. Solo ve las entregas del
 * conductor enlazado a su usuario ({@code Driver.userId}); una entrega de otro conductor se informa como no
 * encontrada. Usa el mismo formato que la lista del distribuidor.
 */
@RestController
@RequestMapping(value = "/api/operator/deliveries", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Entregas del operario", description = "Entregas asignadas al conductor operario autenticado")
public class OperatorDeliveriesController {

    private final DeliveryQueryService deliveryQueryService;
    private final TenantAccess tenantAccess;
    private final FleetCatalog fleetCatalog;
    private final ProviderDeliveryResourceFromDomainAssembler assembler;

    public OperatorDeliveriesController(DeliveryQueryService deliveryQueryService,
                                        TenantAccess tenantAccess,
                                        FleetCatalog fleetCatalog,
                                        ProviderDeliveryResourceFromDomainAssembler assembler) {
        this.deliveryQueryService = deliveryQueryService;
        this.tenantAccess = tenantAccess;
        this.fleetCatalog = fleetCatalog;
        this.assembler = assembler;
    }

    /**
     * Lista las entregas del operario autenticado.
     *
     * <p>Solo las del conductor enlazado a su usuario, ordenadas por inicio de ventana (las que no tienen ventana al final).</p>
     */
    @Operation(summary = "Listar mis entregas",
            description = "Devuelve las entregas asignadas al conductor del operario autenticado, con el formato de la lista del distribuidor más receiverName, ordenadas por windowStart. Un operario sin conductor enlazado recibe una lista vacía.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entregas propias o lista vacía."),
            @ApiResponse(responseCode = "403", description = "El usuario no tiene el rol ROLE_OPERATOR.")
    })
    @GetMapping
    @PreAuthorize("@currentUserAccess.isOperator()")
    public ResponseEntity<List<ProviderDeliveryResource>> list() {
        var driver = currentDriver();
        if (driver.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }
        var resources = deliveryQueryService.handle(new GetDeliveriesByDriverQuery(driver.get().id())).stream()
                .filter(delivery -> driver.get().providerId().equals(delivery.getProviderId()))
                .map(assembler::toResourceFromDomain)
                .sorted(Comparator.comparing(ProviderDeliveryResource::windowStart,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ProviderDeliveryResource::id))
                .toList();
        return ResponseEntity.ok(resources);
    }

    /**
     * Consulta una entrega del operario autenticado.
     *
     * <p>Una entrega que no existe o que es de otro conductor se informa como no encontrada.</p>
     */
    @Operation(summary = "Consultar una de mis entregas",
            description = "Devuelve la entrega indicada si está asignada al conductor del operario autenticado.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entrega devuelta."),
            @ApiResponse(responseCode = "403", description = "El usuario no tiene el rol ROLE_OPERATOR."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe o no está asignada al operario autenticado.")
    })
    @GetMapping("/{deliveryId}")
    @PreAuthorize("@currentUserAccess.isOperator()")
    public ResponseEntity<ProviderDeliveryResource> get(@PathVariable Long deliveryId) {
        var driver = currentDriver().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return deliveryQueryService.handle(new GetDeliveryByIdQuery(deliveryId))
                .filter(delivery -> driver.id().equals(delivery.getDriverId())
                        && driver.providerId().equals(delivery.getProviderId()))
                .map(delivery -> ResponseEntity.ok(assembler.toResourceFromDomain(delivery)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private Optional<FleetCatalog.DriverSnapshot> currentDriver() {
        return tenantAccess.currentOperatorUserId().flatMap(fleetCatalog::findDriverByUserId);
    }
}
