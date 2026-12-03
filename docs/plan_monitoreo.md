# Plan de Monitoreo y Observabilidad — Sistema Sanval

## 1. Objetivo
Garantizar la visibilidad operativa en tiempo real del backend (`ApiServidor`), la base de datos (`SanvalDB`), el flujo web (`Web_Sanval`) y el panel administrativo (`FrmAdministrador`), permitiendo detectar fallas de conexión, errores SQL, intentos inválidos y alertas de inventario crítico de forma temprana.

---

## 2. Arquitectura de Monitoreo

El sistema implementa dos componentes principales dentro del paquete `monitoreo`:

1. **`LoggerSanval.java`** (`SistemaSanval/src/monitoreo/LoggerSanval.java`):
   - Registra eventos estructurados de manera simultánea en **consola** (`stdout`/`stderr`) y en el archivo persistente **`logs/sanval_sistema.log`** (codificación `UTF-8`, sincronizado entre hilos).
   - Aplica sanitización contra inyección de logs (`CWE-117`) mediante `ValidadorEntrada.limpiarParaLog(...)` eliminando saltos de línea y caracteres de control en mensajes provenientes de entradas externas.
   - Formato estándar de línea:
     ```text
     YYYY-MM-DD HH:mm:ss.SSS | NIVEL | MODULO                 | Mensaje descriptivo [| excepcion=Tipo: detalle]
     ```

2. **`MonitorSistema.java`** (`SistemaSanval/src/monitoreo/MonitorSistema.java`):
   - Registra métricas en memoria de forma thread-safe (`AtomicLong`, `Instant`).
   - Evalúa bajo demanda la salud de `SanvalDB` (`verificarConexionBD()`), midiendo conectividad, latencia en milisegundos, total de productos registrados y cantidad de productos en stock crítico (`<= 10` unidades).
   - Expone las métricas en:
     - **Endpoint HTTP JSON:** `GET http://localhost:8080/Salud` y `GET http://localhost:8080/Metricas`.
     - **Ejecución directa CLI / diagnóstica:** `MonitorSistema.main(String[] args)` (`obtenerResumenTexto()`).

---

## 3. Niveles de Severidad y Eventos Monitoreados

| Nivel | Criterio de Uso | Eventos Clave Registrados |
| :--- | :--- | :--- |
| **`INFO`** | Operación normal y trazabilidad de negocio | Inicio y detención ordenada (`ShutdownHook`) de `ApiServidor`, conexión exitosa a `SanvalDB`, ventas exitosas desde `Web_Sanval`, consultas a `/Mensajes`, guardado de formularios `/Contacto`, operaciones CRUD exitosas en `FrmAdministrador` (`REGISTRAR`, `ACTUALIZAR_STOCK`, `ELIMINAR`, `LISTAR`), ejecución de respaldos y mantenimiento. |
| **`WARN`** | Condición anómala recuperable o rechazo de negocio/seguridad | Stock insuficiente en `/Comprar` o `ProductoDAOImpl.reducirStock`, SKU inexistente o con formato inválido, parámetros faltantes o correo inválido en `/Contacto`, método HTTP no permitido (`405`), ID inválido en `/Mensajes`, validaciones fallidas en `FrmAdministrador`, alertas de stock crítico (`<= 10`) o anomalías detectadas en auditoría de inventario. |
| **`ERROR`** | Falla crítica técnica que impide completar una operación | Error de conexión o caída de `SanvalDB`, ausencia de driver JDBC, `SQLException` en DAOs o transacciones con rollback, errores inesperados en manejadores HTTP o fallos de respaldo `mysqldump`. |

---

## 4. Métricas de Salud y Rendimiento

El objeto expuesto por `MonitorSistema.obtenerMetricasJson()` reporta:

| Métrica | Descripción |
| :--- | :--- |
| `estado` | `"UP"` si `SanvalDB` responde al `SELECT 1`; `"DEGRADED"` si la BD está inaccesible. |
| `uptimeSegundos` / `uptimeFormateado` | Tiempo continuo de actividad del proceso (`HH:mm:ss`). |
| `baseDatos.conectada` | Estado booleano de conexión hacia `SanvalDB`. |
| `baseDatos.latenciaMs` | Tiempo de respuesta del chequeo SQL hacia MySQL en milisegundos. |
| `baseDatos.totalProductos` | Conteo actual de registros en la tabla `Producto`. |
| `baseDatos.productosStockCritico` | Productos con `cantidadActual <= 10` en `Inventario`. |
| `metricas.totalPeticionesHttp` | Cantidad total de peticiones recibidas en `ApiServidor`. |
| `metricas.totalOperacionesCrud` | Cantidad de operaciones ejecutadas por los DAOs. |
| `metricas.comprasExitosas` / `comprasFallidas` | Balance de ventas procesadas desde `Web_Sanval`. |
| `metricas.mensajesContacto` | Formularios de contacto guardados exitosamente. |
| `metricas.erroresRegistrados` / `advertenciasRegistradas` | Contadores acumulados de incidencias (`ERROR` y `WARN`). |
| `metricas.latenciaPromedioMs` / `ultimaLatenciaMs` | Rendimiento de respuesta de los endpoints HTTP. |

---

## 5. Umbrales de Alerta y Respuesta Operativa

| Indicador | Umbral de Alerta | Acción Recomendada |
| :--- | :--- | :--- |
| Estado de `SanvalDB` | `conectada == false` (`estado: "DEGRADED"`) | Verificar servicio `MySQL80`, revisar credenciales `SANVAL_DB_*` y consultar los últimos registros `ERROR` en `logs/sanval_sistema.log`. |
| Latencia de BD / HTTP | `latenciaMs > 500 ms` sostenido | Revisar carga del servidor MySQL, bloqueos de tabla y estado de índices en `Producto`/`Inventario`. |
| Errores consecutivos | `erroresRegistrados` en aumento rápido | Inspeccionar `ultimoError` en `/Salud` y filtrar líneas `\| ERROR \|` en `logs/sanval_sistema.log`. |
| Stock crítico | `productosStockCritico > 0` (`<= 10` uds.) | Ejecutar `MantenimientoSistema` (`--auditar-inventario`) y coordinar reposición en `FrmAdministrador`. |
| Tamaño del log | `logs/sanval_sistema.log >= 5 MB` | Ejecutar rotación automática con `mantenimiento/mantenimiento_sanval.ps1` o `MantenimientoSistema --rotar-logs`. |

---

## 6. Comandos Rápidos de Inspección

- **Consultar salud vía HTTP (PowerShell):**
  ```powershell
  Invoke-RestMethod http://localhost:8080/Salud
  ```
- **Consultar salud desde Java / Maven:**
  ```powershell
  mvn exec:java "-Dexec.mainClass=monitoreo.MonitorSistema"
  ```
- **Ver los últimos 30 eventos del log:**
  ```powershell
  Get-Content .\logs\sanval_sistema.log -Tail 30
  ```
