# Entregas del operario (app móvil del conductor)

Conductor y operario son la misma persona: un `Driver` (módulo fleet) con una cuenta `User` con rol `ROLE_OPERATOR`, enlazada por `Driver.userId` (ver [provider-driver-access.md](provider-driver-access.md)). Todas las rutas requieren JWT con `ROLE_OPERATOR`. El conductor se obtiene del usuario autenticado; no se acepta `driverId`, `providerId` ni `organizationId` por parámetro. Las listas vacías son `[]`. Los ejemplos son ilustrativos; los IDs provienen de respuestas reales de la API.

## Rutas

| Método | Ruta | Descripción |
|---|---|---|
| GET | `/api/operator/deliveries` | Entregas asignadas al conductor del operario, ordenadas por `windowStart` |
| GET | `/api/operator/deliveries/{deliveryId}` | Una de esas entregas |
| POST | `/api/deliveries/{deliveryId}/start` | Inicia la entrega (ASSIGNED → STARTED) |
| POST | `/api/deliveries/{deliveryId}/arrive` | Registra la llegada (STARTED → ARRIVED) |
| POST | `/api/deliveries/{deliveryId}/complete` | Completa con volumen y receptor |
| POST | `/api/deliveries/{deliveryId}/fail` | Marca la entrega como fallida (`{"reason": "..."}`) |

Las cuatro acciones `POST` son las mismas del distribuidor; ahora también las acepta el `ROLE_OPERATOR` cuyo conductor tiene asignada la entrega. `cancel` sigue siendo exclusivo del distribuidor.

## Respuesta de ejemplo (`GET /api/operator/deliveries`)

Mismo formato que `GET /api/deliveries` del distribuidor ([provider-deliveries.md](provider-deliveries.md)), con `receiverName` al final.

```json
[
  {
    "id": 58,
    "orderId": 91,
    "status": "DISPATCHED",
    "physicalState": "ASSIGNED",
    "driver": { "id": 8, "firstName": "Ana", "lastName": "Díaz" },
    "tanker": { "id": 12, "licensePlate": "ABC-123" },
    "scheduledDate": "2026-10-02",
    "windowStart": "2026-10-02T13:00:00Z",
    "windowEnd": "2026-10-02T15:00:00Z",
    "buyerCompanyId": 4,
    "buyerCompanyName": "Comprador SAC",
    "customerAccountId": 7,
    "siteId": 10,
    "deliveryAddress": "Planta Lima",
    "requestedVolume": 800.0,
    "unit": "LITRE",
    "deliveredVolume": null,
    "receiverName": null
  }
]
```

## Completar una entrega

`POST /api/deliveries/{deliveryId}/complete`

```json
{ "deliveredVolume": 780.0, "receiverName": "María Quispe" }
```

`receiverName` (máximo 120 caracteres, se recorta) es **obligatorio** cuando completa un `ROLE_OPERATOR` y **opcional** para el distribuidor. La respuesta (`DeliveryResource`) y la lista del distribuidor (`ProviderDeliveryResource`) incluyen `receiverName`.

## Autorización y errores

- 403 en `/api/operator/**` si el usuario no tiene `ROLE_OPERATOR` (un distribuidor tampoco puede usarlas).
- 404 si la entrega no existe o es de otro conductor (también de otro distribuidor); el operario nunca distingue entre ambos casos. Lo mismo en `start`, `arrive`, `complete` y `fail`.
- 404 si un operario llama a `cancel`, aunque la entrega sea suya.
- 400 en `complete` si el volumen no es válido como evidencia, si `receiverName` supera 120 caracteres o si falta/está vacío cuando completa un operario.
- 409 si el estado físico no permite la transición; 422 si no se puede resolver el volumen solicitado de la orden.
- Un operario sin conductor enlazado recibe `[]` en la lista y 404 en el detalle.

## Semántica

La lista incluye todas las entregas del conductor (también completadas, fallidas y canceladas) ordenadas por `windowStart` ascendente; las que no tienen ventana van al final y el empate se desempata por `id`. La ventana, el comprador y la dirección salen de la reserva y la orden correlacionadas, igual que en la lista del distribuidor.

## Notificaciones al conductor

Se entregan en `GET /api/me/notifications` (canal `IN_APP`), solo al usuario del conductor asignado y una vez por transición. El operario no tiene membresía en la organización del distribuidor, por lo que no recibe las notificaciones de ese tenant.

| Tipo | Cuándo | Título | Mensaje | `referenceId` |
|---|---|---|---|---|
| `DELIVERY_ASSIGNED` | Se publica `delivery.assigned.v1` | Nueva entrega asignada | Tienes una nueva entrega asignada. Revísala en Mis entregas. | `deliveryId` |
| `DELIVERY_CANCELLED` | El distribuidor cancela (`delivery.failed.v1` con `terminalState = CANCELLED`) | Entrega cancelada | El distribuidor canceló una de tus entregas. | `deliveryId` |

Un fallo operativo (`terminalState = FAILED`) no genera notificación al conductor. Un conductor sin cuenta no recibe nada.

## Trazabilidad y límites

La UI de la app móvil, el refresco de la lista y el registro de GPS son responsabilidad del cliente; esta colección no incluye telemetría de cisterna.
