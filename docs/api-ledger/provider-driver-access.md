# Acceso de operario para un conductor

El distribuidor da a uno de sus conductores una cuenta con la que ingresa a la app móvil. Requiere JWT con `ROLE_PROVIDER` e identidad de proveedor, que se obtiene del principal autenticado (nunca del cuerpo). Los ejemplos son ilustrativos; los IDs provienen de respuestas reales de la API.

## Ruta

`POST /api/drivers/{driverId}/access`

## Solicitud de ejemplo

```json
{ "username": "ana.diaz@transportes.example", "password": "Secreto123" }
```

`username`: obligatorio, máximo 100 caracteres. `password`: al menos 8 caracteres y como máximo 72 **bytes** en UTF-8 (límite de BCrypt; una tilde pesa 2 bytes y un emoji 4), con el mismo hash del registro.

## Respuesta de ejemplo (201)

`DriverResource`, ahora con `userId` del usuario creado:

```json
{
  "id": 8,
  "providerId": 2,
  "userId": 31,
  "firstName": "Ana",
  "lastName": "Díaz",
  "licenseNumber": "Q12345678",
  "phoneNumber": "999000111",
  "email": "ana@example.com",
  "status": "AVAILABLE",
  "active": true
}
```

## Autorización y errores

| Código | Caso |
|---|---|
| 201 | Cuenta creada y enlazada al conductor |
| 400 | `username` vacío o mayor a 100, contraseña de menos de 8 caracteres o más de 72 bytes UTF-8, cuerpo ausente |
| 403 | El usuario no tiene identidad de distribuidor (`ROLE_PROVIDER`) |
| 404 | El conductor no existe o pertenece a otro distribuidor |
| 409 | El conductor ya tiene acceso (`userId` enlazado) o el `username` ya existe |

## Semántica

Crea un `User` con `ROLE_OPERATOR` y el `providerId` del distribuidor, sin `companyId` y **sin membresía** en la organización, para que el fan-out de notificaciones del distribuidor no le llegue. Guarda `Driver.userId` en la misma transacción, con la fila del conductor bloqueada (dos peticiones simultáneas se serializan: la segunda recibe 409 y no crea cuenta): las validaciones (propiedad, acceso previo, username, contraseña) ocurren antes de la primera escritura, así que un error no deja una cuenta huérfana. El operario inicia sesión con `POST /api/authentication/sign-in` y el rol llega en `roles: ["ROLE_OPERATOR"]`. `ROLE_OPERATOR` no se puede obtener con `sign-up`.

## Trazabilidad y límites

**Pendiente (fuera de alcance):** no hay endpoint para cambiar la contraseña, revocar ni reasignar la cuenta de un conductor, así que el conductor no puede cambiar la que se le entregó. Además, el `username` no se valida como correo (el restablecimiento por correo solo funciona si el `username` es un correo real). Las rutas del operario se detallan en [operator-deliveries.md](operator-deliveries.md).
