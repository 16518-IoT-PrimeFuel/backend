package com.primefuel.fulltank.platform.fulfillment.interfaces.rest;

import org.springframework.web.server.ResponseStatusException;
import com.primefuel.fulltank.platform.fleet.api.FleetCatalog;
import com.primefuel.fulltank.platform.fulfillment.application.internal.commandservices.DeliveryLifecycleServiceImpl;
import com.primefuel.fulltank.platform.fulfillment.application.queryservices.DeliveryQueryService;
import com.primefuel.fulltank.platform.fulfillment.domain.model.aggregates.Delivery;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.ArriveDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.CancelDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.CompletePhysicalDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.FailDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.StartDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.queries.GetDeliveryByIdQuery;
import com.primefuel.fulltank.platform.fulfillment.domain.repositories.DeliveryStateTransitionRepository;
import com.primefuel.fulltank.platform.fulfillment.interfaces.rest.resources.CompleteDeliveryResource;
import com.primefuel.fulltank.platform.fulfillment.interfaces.rest.resources.DeliveryTransitionResource;
import com.primefuel.fulltank.platform.fulfillment.interfaces.rest.resources.DeliveryResource;
import com.primefuel.fulltank.platform.fulfillment.interfaces.rest.resources.FailDeliveryResource;
import com.primefuel.fulltank.platform.iam.api.TenantAccess;
import com.primefuel.fulltank.platform.shared.application.result.ApplicationError;
import com.primefuel.fulltank.platform.shared.application.result.Result;
import com.primefuel.fulltank.platform.shared.interfaces.rest.transform.ResponseEntityAssembler;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.function.Function;

/**
 * Ciclo físico de entrega (S14/T14-A): asignar, iniciar, llegar, completar, fallar y cancelar.
 * Solo el distribuidor propietario puede avanzar la entrega; iniciar, llegar, completar y fallar también las
 * puede hacer el operario (ROLE_OPERATOR) cuyo conductor tiene asignada la entrega, y cancelar es solo del
 * distribuidor. Cualquier otro caso responde 404. Las transiciones inválidas responden 409, el volumen de
 * evidencia inválido (o un receptor ausente o demasiado largo, obligatorio para el operario) responde 400 y un
 * volumen de orden no resoluble al completar responde 422.
 */
@RestController
@RequestMapping(value = "/api/deliveries", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Ciclo de entrega", description = "Transiciones del estado físico de una entrega")
public class DeliveriesController {

    private final DeliveryLifecycleServiceImpl deliveryLifecycleService;
    private final DeliveryQueryService deliveryQueryService;
    private final DeliveryStateTransitionRepository transitionRepository;
    private final TenantAccess tenantAccess;
    private final FleetCatalog fleetCatalog;

    public DeliveriesController(DeliveryLifecycleServiceImpl deliveryLifecycleService,
                                  DeliveryQueryService deliveryQueryService,
                                  DeliveryStateTransitionRepository transitionRepository,
                                  TenantAccess tenantAccess,
                                  FleetCatalog fleetCatalog) {
        this.deliveryLifecycleService = deliveryLifecycleService;
        this.deliveryQueryService = deliveryQueryService;
        this.transitionRepository = transitionRepository;
        this.tenantAccess = tenantAccess;
        this.fleetCatalog = fleetCatalog;
    }

    /**
     * Inicia una entrega en ruta.
     *
     * <p>La inicia el distribuidor propietario o el operario al que está asignada; debe estar en estado asignado.</p>
     */
    @Operation(summary = "Iniciar entrega",
            description = "Avanza a iniciada una entrega que actualmente está asignada. La puede iniciar el distribuidor propietario o el operario (ROLE_OPERATOR) al que está asignada.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entrega iniciada."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe, pertenece a otro distribuidor o no está asignada al operario autenticado."),
            @ApiResponse(responseCode = "409", description = "El estado físico actual no permite iniciar la entrega.")
    })
    @PostMapping("/{deliveryId}/start")
    public ResponseEntity<?> start(@PathVariable Long deliveryId) {
        return advance(deliveryId, true,
                delivery -> deliveryLifecycleService.handle(new StartDeliveryCommand(deliveryId)));
    }

    /**
     * Marca la llegada de una entrega.
     *
     * <p>La registra el distribuidor propietario o el operario al que está asignada; la entrega debe estar en ruta.</p>
     */
    @Operation(summary = "Registrar llegada de entrega",
            description = "Avanza a llegada una entrega en ruta. La puede registrar el distribuidor propietario o el operario (ROLE_OPERATOR) al que está asignada.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Llegada de la entrega registrada."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe, pertenece a otro distribuidor o no está asignada al operario autenticado."),
            @ApiResponse(responseCode = "409", description = "El estado físico actual no permite registrar la llegada.")
    })
    @PostMapping("/{deliveryId}/arrive")
    public ResponseEntity<?> arrive(@PathVariable Long deliveryId) {
        return advance(deliveryId, true,
                delivery -> deliveryLifecycleService.handle(new ArriveDeliveryCommand(deliveryId)));
    }

    /**
     * Completa una entrega y registra el volumen entregado y quién recibió como evidencia.
     *
     * <p>La completa el distribuidor propietario o el operario al que está asignada. El volumen entregado debe ser válido y también debe poder resolverse el volumen solicitado de la orden; al completar desde llegada se registra la descarga dentro de la misma transacción. El nombre del receptor (máximo 120 caracteres) es opcional para el distribuidor y obligatorio para el operario.</p>
     */
    @Operation(summary = "Completar entrega",
            description = "Cierra una entrega y registra el volumen entregado y el nombre de quien recibió. La orden debe aportar el volumen solicitado para cerrar el historial. receiverName es obligatorio si completa un operario (ROLE_OPERATOR) y opcional para el distribuidor.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entrega completada."),
            @ApiResponse(responseCode = "400", description = "El volumen entregado no es válido como evidencia, o receiverName supera 120 caracteres o falta cuando completa un operario."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe, pertenece a otro distribuidor o no está asignada al operario autenticado."),
            @ApiResponse(responseCode = "409", description = "El estado actual impide completar la entrega o hubo una transición concurrente."),
            @ApiResponse(responseCode = "422", description = "No se pudo resolver el volumen solicitado para cerrar la entrega.")
    })
    @PostMapping("/{deliveryId}/complete")
    public ResponseEntity<?> complete(@PathVariable Long deliveryId,
                                      @RequestBody CompleteDeliveryResource resource) {
        return advance(deliveryId, true, delivery -> {
            // Only the provider may close without naming the receiver; the operator is the one on site.
            if (!ownsAsProvider(delivery) && (resource.receiverName() == null || resource.receiverName().isBlank())) {
                return Result.failure(ApplicationError.validationError("receiverName",
                        "The receiver name is required when the operator completes a delivery"));
            }
            return deliveryLifecycleService.handle(new CompletePhysicalDeliveryCommand(
                    deliveryId, resource.deliveredVolume(), resource.receiverName()));
        });
    }

    /**
     * Marca una entrega como fallida.
     *
     * <p>La marca el distribuidor propietario o el operario al que está asignada. El motivo es obligatorio y el estado fallido es terminal.</p>
     */
    @Operation(summary = "Marcar entrega fallida",
            description = "Registra un fallo terminal para la entrega y guarda el motivo indicado. Lo puede hacer el distribuidor propietario o el operario (ROLE_OPERATOR) al que está asignada.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entrega marcada como fallida."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe, pertenece a otro distribuidor o no está asignada al operario autenticado."),
            @ApiResponse(responseCode = "409", description = "El estado actual impide marcarla como fallida o hubo una transición concurrente.")
    })
    @PostMapping("/{deliveryId}/fail")
    public ResponseEntity<?> fail(@PathVariable Long deliveryId,
                                  @RequestBody FailDeliveryResource resource) {
        return advance(deliveryId, true,
                delivery -> deliveryLifecycleService.handle(new FailDeliveryCommand(deliveryId, resource.reason())));
    }

    /**
     * Cancela una entrega.
     *
     * <p>Solo el distribuidor propietario puede cancelarla; un operario recibe 404 aunque la entrega sea suya. La cancelación es terminal y requiere motivo.</p>
     */
    @Operation(summary = "Cancelar entrega",
            description = "Registra la cancelación terminal de una entrega propia y guarda el motivo indicado. Es exclusivo del distribuidor.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entrega cancelada."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe, pertenece a otro distribuidor o quien llama es un operario."),
            @ApiResponse(responseCode = "409", description = "El estado actual impide cancelarla o hubo una transición concurrente.")
    })
    @PostMapping("/{deliveryId}/cancel")
    public ResponseEntity<?> cancel(@PathVariable Long deliveryId,
                                    @RequestBody FailDeliveryResource resource) {
        return advance(deliveryId, false,
                delivery -> deliveryLifecycleService.handle(new CancelDeliveryCommand(deliveryId, resource.reason())));
    }

    /**
     * Consulta una entrega y su estado físico.
     *
     * <p>Solo consulta entregas propias del distribuidor autenticado; las ajenas responden como no encontradas.</p>
     */
    @Operation(summary = "Consultar entrega",
            description = "Devuelve una entrega propia con su estado heredado y su estado físico vigente.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Entrega devuelta."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe o pertenece a otro distribuidor.")
    })
    @GetMapping("/{deliveryId}")
    public ResponseEntity<DeliveryResource> get(@PathVariable Long deliveryId) {
        if (!owns(deliveryId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return deliveryQueryService.handle(new GetDeliveryByIdQuery(deliveryId))
                .map(delivery -> new ResponseEntity<>(toResource(delivery), HttpStatus.OK))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * Lista el historial inmutable de estados de una entrega.
     *
     * <p>Solo lo consulta el distribuidor propietario. Cada registro conserva la transición física, la versión del agregado y su instante para reconstruir la historia.</p>
     */
    @Operation(summary = "Listar transiciones de una entrega",
            description = "Devuelve el historial inmutable de transiciones físicas de una entrega propia, con sus versiones e instantes.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Transiciones de estado devueltas."),
            @ApiResponse(responseCode = "404", description = "La entrega no existe o pertenece a otro distribuidor.")
    })
    @GetMapping("/{deliveryId}/transitions")
    public ResponseEntity<List<DeliveryTransitionResource>> transitions(@PathVariable Long deliveryId) {
        if (!owns(deliveryId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var resources = transitionRepository.findByDeliveryId(deliveryId).stream()
                .map(transition -> new DeliveryTransitionResource(transition.id(), transition.fromState(),
                        transition.toState(), transition.aggregateVersion(), transition.occurredAt()))
                .toList();
        return new ResponseEntity<>(resources, HttpStatus.OK);
    }

    /** Runs {@code action} when the caller is the owning provider or, if allowed, the delivery's operator. */
    private ResponseEntity<?> advance(Long deliveryId, boolean operatorAllowed,
                                      Function<Delivery, Result<Delivery, ApplicationError>> action) {
        var delivery = deliveryQueryService.handle(new GetDeliveryByIdQuery(deliveryId))
                .filter(found -> ownsAsProvider(found) || operatorAllowed && drivesAsOperator(found))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntityAssembler.toResponseEntityFromResult(
                action.apply(delivery), DeliveriesController::toResource, HttpStatus.OK);
    }

    private boolean owns(Long deliveryId) {
        return deliveryQueryService.handle(new GetDeliveryByIdQuery(deliveryId))
                .map(this::ownsAsProvider)
                .orElse(false);
    }

    private boolean ownsAsProvider(Delivery delivery) {
        return tenantAccess.currentProviderId()
                .filter(providerId -> providerId.equals(delivery.getProviderId()))
                .isPresent();
    }

    /** The operator's Driver (linked by userId) is the one assigned to the delivery, within the same provider. */
    private boolean drivesAsOperator(Delivery delivery) {
        return tenantAccess.currentOperatorUserId()
                .flatMap(fleetCatalog::findDriverByUserId)
                .filter(driver -> driver.id().equals(delivery.getDriverId())
                        && driver.providerId().equals(delivery.getProviderId()))
                .isPresent();
    }

    private static DeliveryResource toResource(Delivery delivery) {
        return new DeliveryResource(delivery.getId(), delivery.getOrderId(), delivery.getProviderId(),
                delivery.getDriverId(), delivery.getVehicleId(), delivery.getStatus(),
                delivery.currentPhysicalState(), delivery.getRequestedVolume(), delivery.getDeliveredVolume(), delivery.getReceiverName(),
                delivery.getDispatchedAt(), delivery.getStartedAt(), delivery.getArrivedAt(),
                delivery.getDeliveringAt(), delivery.getDeliveredAt(), delivery.getNotes(),
                delivery.getVersion());
    }
}
