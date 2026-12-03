package monitoreo;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicLong;
import modelo.Conexion;
import util.ValidadorEntrada;

/**
 * Monitor central de salud y rendimiento del Sistema Sanval.
 * Expone el estado de conexión a SanvalDB, total de peticiones/operaciones,
 * errores registrados, latencia y tiempo activo del sistema.
 */
public class MonitorSistema {

    private static final MonitorSistema INSTANCIA = new MonitorSistema();
    private static final DateTimeFormatter FORMATO_ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final Instant fechaInicio;
    private final AtomicLong totalPeticiones = new AtomicLong(0);
    private final AtomicLong totalOperacionesCrud = new AtomicLong(0);
    private final AtomicLong comprasExitosas = new AtomicLong(0);
    private final AtomicLong comprasFallidas = new AtomicLong(0);
    private final AtomicLong mensajesContactoRecibidos = new AtomicLong(0);
    private final AtomicLong erroresRegistrados = new AtomicLong(0);
    private final AtomicLong advertenciasRegistradas = new AtomicLong(0);
    private final AtomicLong sumaLatenciasMs = new AtomicLong(0);
    private final AtomicLong conteoLatencias = new AtomicLong(0);
    private final AtomicLong ultimaLatenciaMs = new AtomicLong(0);

    private volatile String ultimoError = "Ninguno";
    private volatile String ultimoEvento = "Sistema inicializado";

    private MonitorSistema() {
        this.fechaInicio = Instant.now();
    }

    public static MonitorSistema obtenerInstancia() {
        return INSTANCIA;
    }

    /**
     * Representa el resultado puntual del chequeo de salud hacia MySQL (SanvalDB).
     */
    public static class EstadoSaludBD {
        private final boolean conectada;
        private final long latenciaMs;
        private final String mensaje;
        private final int totalProductos;
        private final int productosStockCritico;

        public EstadoSaludBD(boolean conectada, long latenciaMs, String mensaje, int totalProductos, int productosStockCritico) {
            this.conectada = conectada;
            this.latenciaMs = latenciaMs;
            this.mensaje = mensaje;
            this.totalProductos = totalProductos;
            this.productosStockCritico = productosStockCritico;
        }

        public boolean isConectada() { return conectada; }
        public long getLatenciaMs() { return latenciaMs; }
        public String getMensaje() { return mensaje; }
        public int getTotalProductos() { return totalProductos; }
        public int getProductosStockCritico() { return productosStockCritico; }
    }

    public void registrarPeticion(String endpoint, int codigoHttp, long duracionMs) {
        totalPeticiones.incrementAndGet();
        long duracionSegura = Math.max(0L, duracionMs);
        sumaLatenciasMs.addAndGet(duracionSegura);
        conteoLatencias.incrementAndGet();
        ultimaLatenciaMs.set(duracionSegura);
        ultimoEvento = "HTTP " + codigoHttp + " " + ValidadorEntrada.limpiarParaLog(endpoint);
    }

    public void registrarCompra(boolean exitosa, String sku) {
        if (exitosa) {
            comprasExitosas.incrementAndGet();
        } else {
            comprasFallidas.incrementAndGet();
        }
        ultimoEvento = (exitosa ? "Compra OK: " : "Compra fallida: ") + ValidadorEntrada.limpiarParaLog(sku);
    }

    public void registrarContacto(boolean exitoso) {
        if (exitoso) {
            mensajesContactoRecibidos.incrementAndGet();
            ultimoEvento = "Mensaje de contacto almacenado";
        }
    }

    public void registrarOperacionCrud(String operacion, boolean exitosa) {
        totalOperacionesCrud.incrementAndGet();
        ultimoEvento = "CRUD " + ValidadorEntrada.limpiarParaLog(operacion) + (exitosa ? " OK" : " ERROR");
    }

    public void registrarAdvertencia(String origen, String detalle) {
        advertenciasRegistradas.incrementAndGet();
        ultimoEvento = "WARN [" + ValidadorEntrada.limpiarParaLog(origen) + "] " + ValidadorEntrada.limpiarParaLog(detalle);
    }

    public void registrarError(String origen, String detalle) {
        erroresRegistrados.incrementAndGet();
        ultimoError = "[" + ValidadorEntrada.limpiarParaLog(origen) + "] " + ValidadorEntrada.limpiarParaLog(detalle);
    }

    public long getTiempoActivoSegundos() {
        return Duration.between(fechaInicio, Instant.now()).getSeconds();
    }

    public String getTiempoActivoFormateado() {
        long totalSeg = getTiempoActivoSegundos();
        long horas = totalSeg / 3600;
        long minutos = (totalSeg % 3600) / 60;
        long segundos = totalSeg % 60;
        return String.format("%02d:%02d:%02d", horas, minutos, segundos);
    }

    public long getTotalPeticiones() { return totalPeticiones.get(); }
    public long getTotalOperacionesCrud() { return totalOperacionesCrud.get(); }
    public long getTotalOperaciones() { return totalPeticiones.get() + totalOperacionesCrud.get(); }
    public long getComprasExitosas() { return comprasExitosas.get(); }
    public long getComprasFallidas() { return comprasFallidas.get(); }
    public long getMensajesContactoRecibidos() { return mensajesContactoRecibidos.get(); }
    public long getErroresRegistrados() { return erroresRegistrados.get(); }
    public long getAdvertenciasRegistradas() { return advertenciasRegistradas.get(); }
    public long getUltimaLatenciaMs() { return ultimaLatenciaMs.get(); }
    public String getUltimoError() { return ultimoError; }
    public String getUltimoEvento() { return ultimoEvento; }

    public double getLatenciaPromedioMs() {
        long conteo = conteoLatencias.get();
        if (conteo == 0) {
            return 0.0;
        }
        return (double) sumaLatenciasMs.get() / conteo;
    }

    /**
     * Evalúa en tiempo real la conexión a MySQL (SanvalDB) y métricas básicas de catálogo.
     */
    public EstadoSaludBD verificarConexionBD() {
        long inicio = System.currentTimeMillis();
        Connection con = Conexion.conectarSilencioso();
        if (con == null) {
            long latencia = System.currentTimeMillis() - inicio;
            return new EstadoSaludBD(false, latencia, "Sin conexión a MySQL (SanvalDB)", 0, 0);
        }

        int totalProductos = 0;
        int stockCritico = 0;
        try (Connection c = con) {
            try (PreparedStatement psPing = c.prepareStatement("SELECT 1");
                 ResultSet rsPing = psPing.executeQuery()) {
                if (!rsPing.next()) {
                    return new EstadoSaludBD(false, System.currentTimeMillis() - inicio, "Ping SQL sin respuesta", 0, 0);
                }
            }

            try (PreparedStatement psResumen = c.prepareStatement(
                    "SELECT COUNT(*) AS total, " +
                    "SUM(CASE WHEN COALESCE(i.cantidadActual, 0) <= 10 THEN 1 ELSE 0 END) AS criticos " +
                    "FROM Producto p LEFT JOIN Inventario i ON p.idProducto = i.idProducto");
                 ResultSet rsResumen = psResumen.executeQuery()) {
                if (rsResumen.next()) {
                    totalProductos = rsResumen.getInt("total");
                    stockCritico = rsResumen.getInt("criticos");
                }
            }

            long latencia = System.currentTimeMillis() - inicio;
            return new EstadoSaludBD(true, latencia, "Conectado a SanvalDB", totalProductos, stockCritico);
        } catch (SQLException e) {
            long latencia = System.currentTimeMillis() - inicio;
            return new EstadoSaludBD(false, latencia, "Error SQL al verificar salud: " + e.getMessage(), 0, 0);
        }
    }

    /**
     * Genera un JSON válido con el estado de salud y las métricas de rendimiento.
     */
    public String obtenerMetricasJson() {
        EstadoSaludBD bd = verificarConexionBD();
        String estadoGeneral = bd.isConectada() ? "UP" : "DEGRADED";

        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"servicio\": \"SistemaSanval-API\",\n");
        json.append("  \"estado\": \"").append(estadoGeneral).append("\",\n");
        json.append("  \"timestamp\": \"").append(LocalDateTime.now().format(FORMATO_ISO)).append("\",\n");
        json.append("  \"uptimeSegundos\": ").append(getTiempoActivoSegundos()).append(",\n");
        json.append("  \"uptimeFormateado\": \"").append(getTiempoActivoFormateado()).append("\",\n");
        json.append("  \"baseDatos\": {\n");
        json.append("    \"nombre\": \"SanvalDB\",\n");
        json.append("    \"conectada\": ").append(bd.isConectada()).append(",\n");
        json.append("    \"latenciaMs\": ").append(bd.getLatenciaMs()).append(",\n");
        json.append("    \"mensaje\": \"").append(escaparJson(bd.getMensaje())).append("\",\n");
        json.append("    \"totalProductos\": ").append(bd.getTotalProductos()).append(",\n");
        json.append("    \"productosStockCritico\": ").append(bd.getProductosStockCritico()).append("\n");
        json.append("  },\n");
        json.append("  \"metricas\": {\n");
        json.append("    \"totalPeticionesHttp\": ").append(totalPeticiones.get()).append(",\n");
        json.append("    \"totalOperacionesCrud\": ").append(totalOperacionesCrud.get()).append(",\n");
        json.append("    \"totalOperaciones\": ").append(getTotalOperaciones()).append(",\n");
        json.append("    \"comprasExitosas\": ").append(comprasExitosas.get()).append(",\n");
        json.append("    \"comprasFallidas\": ").append(comprasFallidas.get()).append(",\n");
        json.append("    \"mensajesContacto\": ").append(mensajesContactoRecibidos.get()).append(",\n");
        json.append("    \"advertenciasRegistradas\": ").append(advertenciasRegistradas.get()).append(",\n");
        json.append("    \"erroresRegistrados\": ").append(erroresRegistrados.get()).append(",\n");
        json.append("    \"latenciaPromedioMs\": ").append(String.format(java.util.Locale.US, "%.2f", getLatenciaPromedioMs())).append(",\n");
        json.append("    \"ultimaLatenciaMs\": ").append(ultimaLatenciaMs.get()).append("\n");
        json.append("  },\n");
        json.append("  \"ultimoEvento\": \"").append(escaparJson(ultimoEvento)).append("\",\n");
        json.append("  \"ultimoError\": \"").append(escaparJson(ultimoError)).append("\"\n");
        json.append("}");
        return json.toString();
    }

    /**
     * Genera un reporte legible para consola o diagnóstico rápido.
     */
    public String obtenerResumenTexto() {
        EstadoSaludBD bd = verificarConexionBD();
        return String.format(
                "=== MONITOR SISTEMA SANVAL ===%n" +
                "Estado general       : %s%n" +
                "Tiempo activo        : %s (%d s)%n" +
                "Conexión SanvalDB    : %s (%d ms) - %s%n" +
                "Productos / Críticos : %d / %d%n" +
                "Peticiones HTTP      : %d%n" +
                "Operaciones CRUD     : %d%n" +
                "Compras (OK / Error) : %d / %d%n" +
                "Mensajes contacto    : %d%n" +
                "Errores / Warnings   : %d / %d%n" +
                "Latencia promedio    : %.2f ms%n" +
                "Archivo de logs      : %s%n",
                bd.isConectada() ? "UP" : "DEGRADED",
                getTiempoActivoFormateado(), getTiempoActivoSegundos(),
                bd.isConectada() ? "ACTIVA" : "DESCONECTADA", bd.getLatenciaMs(), bd.getMensaje(),
                bd.getTotalProductos(), bd.getProductosStockCritico(),
                totalPeticiones.get(),
                totalOperacionesCrud.get(),
                comprasExitosas.get(), comprasFallidas.get(),
                mensajesContactoRecibidos.get(),
                erroresRegistrados.get(), advertenciasRegistradas.get(),
                getLatenciaPromedioMs(),
                LoggerSanval.obtenerRutaArchivoLog()
        );
    }

    /**
     * Reinicia contadores en memoria (útil en baterías de pruebas automatizadas).
     */
    public void reiniciarContadores() {
        totalPeticiones.set(0);
        totalOperacionesCrud.set(0);
        comprasExitosas.set(0);
        comprasFallidas.set(0);
        mensajesContactoRecibidos.set(0);
        erroresRegistrados.set(0);
        advertenciasRegistradas.set(0);
        sumaLatenciasMs.set(0);
        conteoLatencias.set(0);
        ultimaLatenciaMs.set(0);
        ultimoError = "Ninguno";
        ultimoEvento = "Contadores reiniciados";
    }

    private static String escaparJson(String texto) {
        if (texto == null) {
            return "";
        }
        return texto.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", " ")
                .replace("\n", " ");
    }

    public static void main(String[] args) {
        MonitorSistema monitor = MonitorSistema.obtenerInstancia();
        LoggerSanval.info("MonitorSistema", "Ejecutando verificación manual de salud del sistema");
        System.out.println(monitor.obtenerResumenTexto());
    }
}
