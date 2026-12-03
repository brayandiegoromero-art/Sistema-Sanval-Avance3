# Reporte de Pruebas de Software y Seguridad — Sistema Sanval (`I58N-PROY-2026A`)

**Fecha de ejecución:** 2026-12-02  
**Clase de pruebas automatizadas:** `SistemaSanval/src/pruebas/PruebasSeguridadYCalidad.java`  
**Alcance:** Capa de validación (`ValidadorEntrada`), capa DAO (`ProductoDAOImpl`, `MensajeContactoDAOImpl`), conexión (`Conexion`), API HTTP puerto 8080 (`ApiServidor`), monitoreo (`LoggerSanval`, `MonitorSistema`), mantenimiento (`MantenimientoSistema`) y flujo frontend (`Web_Sanval`).

---

## 1. Observaciones Levantadas y Corregidas

Durante la revisión de calidad y seguridad del sistema base se identificaron y corrigieron las siguientes observaciones:

| ID | Severidad | Componente | Observación Detectada | Corrección Implementada |
| :--- | :--- | :--- | :--- | :--- |
| **OBS-01** | Crítica | `ProductoDAOImpl.reducirStock` | No validaba `cantidadRestar > 0` ni `cantidadActual >= ?`, permitiendo stock negativo y aumento indebido de inventario al recibir cantidades negativas. | Validación previa con `ValidadorEntrada.esCantidadPositiva()`, consulta SQL atómica `WHERE i.cantidadActual >= ?`, diagnóstico de SKU inexistente vs stock insuficiente y registro `WARN` en `logs/sanval_sistema.log`. |
| **OBS-02** | Alta | `ApiServidor.ComprarHandler` | Usaba `query.split("=")[1]` sin validar `null`, formato o método HTTP, provocando `NullPointerException` / `ArrayIndexOutOfBoundsException` y permitiendo compras vía `GET`. | Rechazo `405` a métodos distintos de `POST`/`OPTIONS`, parsing seguro con `leerFormulario()`, validación de SKU y rango de cantidad (`400`), y diferenciación `409 STOCK_INSUFICIENTE` vs `500 ERROR_BD`. |
| **OBS-03** | Alta | `Web_Sanval/chatbot.js` y `contacto.html` | `chatbot.js` definía dos veces `procesarCompra(sku)` (una apuntando a `/SistemaSanval/Comprar`) y no aplicaba `encodeURIComponent`. Además, el formulario en `contacto.html` no enviaba datos a `/Contacto`. | Se eliminó la función duplicada, se aplicó `encodeURIComponent`, se diferenciaron respuestas HTTP (`200`, `400`, `409`, `500`) y se implementó `enviarFormularioContacto(event)` conectado al formulario `<form id="formContacto">`. |
| **OBS-04** | Media | `ProductoDAOImpl` y `MensajeContactoDAOImpl` | Faltaban validaciones de nulidad, campos vacíos, precios/stocks negativos y lista blanca de estados; `crearTablaSiNoExiste()` usaba `Statement` crudo y dependía de capturar `NullPointerException`. | Se integró `ValidadorEntrada` en todas las operaciones CRUD, verificación explícita `if (con == null)`, lista blanca (`"Pendiente"`, `"Atendido"`) y uso exclusivo de `PreparedStatement`. |
| **OBS-05** | Media | `ApiServidor` y `LoggerSanval` | Riesgo de Log Injection (`CWE-117`) mediante saltos de línea en entradas externas y lectura sin tope de tamaño en `POST /Contacto`. | Sanitización `ValidadorEntrada.limpiarParaLog()` en todo mensaje registrado y límite de payload de 32 KB (`413 PAYLOAD_DEMASIADO_GRANDE`) en `/Contacto`. |
| **OBS-06** | Baja | `Conexion.java` | Credenciales fijas en código fuente sin soporte para configuración por entorno y falta de cierre explícito en `main()`. | Soporte opcional para `SANVAL_DB_URL`, `SANVAL_DB_USER`, `SANVAL_DB_PASSWORD` (o propiedades JVM `-Dsanval.db.*`) manteniendo compatibilidad por defecto, más cierre con `try-with-resources`. |

---

## 2. Cobertura y Resultados de `PruebasSeguridadYCalidad.java`

La batería automatizada se estructuró en 6 suites independientes:

| Suite | Objetivo | Resultado Observado |
| :--- | :--- | :--- |
| **Suite 1 — Validaciones de entrada** | SKU nulo/vacío/especial/largo, stock negativo, cantidad `<= 0`, precio negativo/`NaN`/`Infinity`, formato de correo, lista blanca de estados, escape XSS y sanitización CWE-117. | **17 / 17 PASS** |
| **Suite 2 — Integridad y excepciones sin BD** | Protección contra `null`, stock/cantidad negativa en DAOs y manejo resiliente sin excepciones no controladas cuando MySQL está inaccesible (`DEGRADED`). | **15 / 15 PASS** |
| **Suite 3 — Auditoría `PreparedStatement` y SQLi** | Verificación estática sobre `ProductoDAOImpl`, `MensajeContactoDAOImpl`, `MonitorSistema` y `MantenimientoSistema` (sin `createStatement`, sin concatenación de variables en SQL) + payloads SQLi en runtime. | **16 / 16 PASS** |
| **Suite 4 — Flujo HTTP, CORS y `Web_Sanval`** | Pruebas reales sobre `ApiServidor` (`OPTIONS /Comprar`, `GET /Comprar -> 405`, `POST /Comprar` malformado `-> 400`, SQLi `-> 400`, `OPTIONS /Contacto`, `POST /Contacto` inválido `-> 400`, `GET /Salud -> 200 JSON`, `GET /Mensajes?atender=abc -> 200`) y contrato de `Web_Sanval`. | **14 / 14 PASS** |
| **Suite 5 — Monitoreo y logging** | Registro estructurado `INFO`/`WARN`/`ERROR` en archivo, sanitización CWE-117, conteo de errores/advertencias, uptime y ruta por defecto `logs/sanval_sistema.log`. | **5 / 5 PASS** |
| **Suite 6 — Integración en vivo contra `SanvalDB`** | Ciclo completo `registrar -> reducirStock -> bloqueo stock negativo HTTP 409 -> actualizarStock -> auditarIntegridad -> eliminar`. | **Omitida (`[SKIP-BD]`)** en el entorno actual por encontrarse el servicio MySQL apagado/no accesible (`CommunicationsException`). |

**Totales de la ejecución verificada (`java -cp ... pruebas.PruebasSeguridadYCalidad`):**
- **Ejecutadas:** `67`
- **Exitosas:** `67`
- **Fallidas:** `0`
- **Omitidas por BD offline:** `1` (Suite 6 condicional)
- **Código de salida:** `0`

---

## 3. Verificación de Flujo CORS y Parámetros (`Web_Sanval` -> API 8080)

Se comprobó mediante `java.net.http.HttpClient` contra una instancia real de `ApiServidor`:
1. **`OPTIONS /Comprar` y `OPTIONS /Contacto`:** devuelven código `204` con `Access-Control-Allow-Origin: *`, `Access-Control-Allow-Methods` adecuado (`POST, OPTIONS`) y `Access-Control-Allow-Headers: Content-Type`.
2. **`GET /Salud` y `GET /Metricas`:** devuelven `200 OK` con `Content-Type: application/json; charset=UTF-8` y cabecera CORS `Access-Control-Allow-Origin: *`.
3. **Protección contra parámetros manipulados:** cualquier solicitud sin `?sku=`, con `sku` vacío, caracteres de inyección SQL o `cantidad <= 0` es interceptada antes de abrir transacciones SQL devolviendo `400 Bad Request`.
4. **Protección XSS en `/Mensajes`:** todos los campos mostrados en HTML (`nombre`, `correo`, `asunto`, `mensaje`, `estado`) pasan por `ValidadorEntrada.escaparHtml(...)`.

---

## 4. Recomendaciones Adicionales para Producción

1. **Ejecutar la Suite 6 con MySQL activo:** una vez iniciado el servicio `MySQL80` con `SanvalDB.sql` cargado, volver a ejecutar `pruebas.PruebasSeguridadYCalidad` para validar el ciclo E2E completo contra la base de datos real.
2. **Restringir origen CORS en producción:** sustituir `Access-Control-Allow-Origin: *` por el origen específico donde se publique `Web_Sanval` (por ejemplo `http://localhost:5500` o el dominio corporativo).
3. **Hashing de contraseñas en `Usuario`:** si en futuras entregas se habilita inicio de sesión con la tabla `Usuario` de `SanvalDB.sql`, almacenar las contraseñas con **BCrypt** o **Argon2** en lugar de texto plano.
