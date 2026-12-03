package mantenimiento;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import modelo.Conexion;
import monitoreo.LoggerSanval;

/**
 * Utilidad de mantenimiento operativo del Sistema Sanval:
 * 1) Rotación, compresión GZIP y limpieza de logs históricos.
 * 2) Revisión de integridad de inventario y catálogo en SanvalDB.
 */
public class MantenimientoSistema {

    private static final String MODULO = "MantenimientoSistema";
    private static final DateTimeFormatter FORMATO_ARCHIVO = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final long TAMANO_MAX_DEFECTO_BYTES = 5L * 1024L * 1024L; // 5 MB
    private static final int DIAS_RETENCION_DEFECTO = 30;

    /**
     * Resultado de la auditoría de integridad del inventario.
     */
    public static class ResultadoAuditoria {
        private final boolean bdDisponible;
        private final int productosSinInventario;
        private final int registrosStockNegativo;
        private final int productosStockCritico;
        private final int productosPrecioInvalido;
        private final List<String> hallazgos;

        public ResultadoAuditoria(boolean bdDisponible, int productosSinInventario, int registrosStockNegativo,
                int productosStockCritico, int productosPrecioInvalido, List<String> hallazgos) {
            this.bdDisponible = bdDisponible;
            this.productosSinInventario = productosSinInventario;
            this.registrosStockNegativo = registrosStockNegativo;
            this.productosStockCritico = productosStockCritico;
            this.productosPrecioInvalido = productosPrecioInvalido;
            this.hallazgos = hallazgos;
        }

        public boolean isBdDisponible() { return bdDisponible; }
        public int getProductosSinInventario() { return productosSinInventario; }
        public int getRegistrosStockNegativo() { return registrosStockNegativo; }
        public int getProductosStockCritico() { return productosStockCritico; }
        public int getProductosPrecioInvalido() { return productosPrecioInvalido; }
        public List<String> getHallazgos() { return hallazgos; }

        public boolean tieneAnomaliasCriticas() {
            return productosSinInventario > 0 || registrosStockNegativo > 0 || productosPrecioInvalido > 0;
        }
    }

    /**
     * Rota el archivo logs/sanval_sistema.log si supera maxBytes (o si forzar es true),
     * lo comprime en logs/archive/ y elimina archivos archivados anteriores a diasRetencion.
     */
    public static boolean rotarYLimpiarLogs(long maxBytes, int diasRetencion, boolean forzar) {
        Path rutaLog = LoggerSanval.obtenerRutaArchivoLog();
        Path dirLogs = rutaLog.getParent();
        if (dirLogs == null) {
            return false;
        }

        try {
            if (!Files.exists(dirLogs)) {
                Files.createDirectories(dirLogs);
            }

            if (Files.exists(rutaLog)) {
                long tamano = Files.size(rutaLog);
                if (forzar || tamano >= maxBytes) {
                    Path dirArchivo = dirLogs.resolve("archive");
                    Files.createDirectories(dirArchivo);

                    String sello = LocalDateTime.now().format(FORMATO_ARCHIVO);
                    Path destinoGz = dirArchivo.resolve("sanval_sistema_" + sello + ".log.gz");

                    comprimirGzip(rutaLog, destinoGz);
                    Files.writeString(rutaLog, "", StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

                    LoggerSanval.info(MODULO, "Log rotado y comprimido en " + destinoGz.getFileName()
                            + " (tamaño previo=" + tamano + " bytes).");
                } else {
                    LoggerSanval.info(MODULO, "Rotación no requerida: sanval_sistema.log (" + tamano
                            + " bytes) por debajo del umbral (" + maxBytes + " bytes).");
                }
            }

            int eliminados = limpiarLogsAntiguos(dirLogs.resolve("archive"), diasRetencion);
            if (eliminados > 0) {
                LoggerSanval.info(MODULO, "Limpieza de logs archivados: " + eliminados + " archivo(s) antiguo(s) eliminado(s).");
            }
            return true;
        } catch (IOException e) {
            LoggerSanval.error(MODULO, "Error al rotar o limpiar logs", e);
            return false;
        }
    }

    private static void comprimirGzip(Path origen, Path destinoGz) throws IOException {
        try (InputStream in = Files.newInputStream(origen);
             OutputStream fos = Files.newOutputStream(destinoGz);
             GZIPOutputStream gzipOut = new GZIPOutputStream(fos)) {
            byte[] buffer = new byte[4096];
            int len;
            while ((len = in.read(buffer)) != -1) {
                gzipOut.write(buffer, 0, len);
            }
        }
    }

    private static int limpiarLogsAntiguos(Path dirArchivo, int diasRetencion) throws IOException {
        if (!Files.exists(dirArchivo) || diasRetencion <= 0) {
            return 0;
        }
        Instant limite = Instant.now().minus(diasRetencion, ChronoUnit.DAYS);
        int eliminados = 0;
        try (Stream<Path> stream = Files.list(dirArchivo)) {
            List<Path> candidatos = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith("sanval_sistema_"))
                    .toList();
            for (Path p : candidatos) {
                if (Files.getLastModifiedTime(p).toInstant().isBefore(limite)) {
                    Files.deleteIfExists(p);
                    eliminados++;
                }
            }
        }
        return eliminados;
    }

    /**
     * Revisa la integridad referencial y lógica del inventario en SanvalDB.
     */
    public static ResultadoAuditoria auditarIntegridadInventario() {
        List<String> hallazgos = new ArrayList<>();
        Connection con = Conexion.conectarSilencioso();
        if (con == null) {
            LoggerSanval.warn(MODULO, "Auditoría de inventario omitida: SanvalDB no está disponible.");
            hallazgos.add("No se pudo conectar con SanvalDB para ejecutar la auditoría.");
            return new ResultadoAuditoria(false, 0, 0, 0, 0, hallazgos);
        }

        int sinInventario = 0;
        int stockNegativo = 0;
        int stockCritico = 0;
        int precioInvalido = 0;

        try (Connection c = con) {
            // 1. Productos sin fila en Inventario
            String sqlSinInv = "SELECT p.codigoSKU, p.descripcion FROM Producto p "
                    + "LEFT JOIN Inventario i ON p.idProducto = i.idProducto "
                    + "WHERE i.idInventario IS NULL";
            try (PreparedStatement ps = c.prepareStatement(sqlSinInv);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sinInventario++;
                    hallazgos.add("Producto sin registro en Inventario: " + rs.getString("codigoSKU"));
                }
            }

            // 2. Stock negativo
            String sqlNeg = "SELECT p.codigoSKU, i.cantidadActual FROM Inventario i "
                    + "INNER JOIN Producto p ON i.idProducto = p.idProducto "
                    + "WHERE i.cantidadActual < 0";
            try (PreparedStatement ps = c.prepareStatement(sqlNeg);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    stockNegativo++;
                    hallazgos.add("ALERTA: Stock negativo en SKU " + rs.getString("codigoSKU")
                            + " (cantidad=" + rs.getInt("cantidadActual") + ")");
                }
            }

            // 3. Stock crítico (<= 10)
            String sqlCrit = "SELECT p.codigoSKU, i.cantidadActual FROM Inventario i "
                    + "INNER JOIN Producto p ON i.idProducto = p.idProducto "
                    + "WHERE i.cantidadActual >= 0 AND i.cantidadActual <= 10";
            try (PreparedStatement ps = c.prepareStatement(sqlCrit);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    stockCritico++;
                    hallazgos.add("Stock crítico (<=10): " + rs.getString("codigoSKU")
                            + " (" + rs.getInt("cantidadActual") + " uds.)");
                }
            }

            // 4. Precios <= 0
            String sqlPrecio = "SELECT codigoSKU, precioUnitario FROM Producto WHERE precioUnitario <= 0";
            try (PreparedStatement ps = c.prepareStatement(sqlPrecio);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    precioInvalido++;
                    hallazgos.add("Precio inválido (<=0) en SKU " + rs.getString("codigoSKU"));
                }
            }

            ResultadoAuditoria res = new ResultadoAuditoria(
                    true, sinInventario, stockNegativo, stockCritico, precioInvalido, hallazgos);

            if (res.tieneAnomaliasCriticas() || stockCritico > 0) {
                LoggerSanval.warn(MODULO, String.format(
                        "Auditoría finalizada con observaciones: sinInv=%d, stockNegativo=%d, stockCritico=%d, precioInvalido=%d",
                        sinInventario, stockNegativo, stockCritico, precioInvalido));
            } else {
                LoggerSanval.info(MODULO, "Auditoría de integridad completada sin anomalías.");
            }
            return res;
        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "Error SQL durante auditoría de integridad", e);
            hallazgos.add("Error SQL: " + e.getMessage());
            return new ResultadoAuditoria(false, sinInventario, stockNegativo, stockCritico, precioInvalido, hallazgos);
        }
    }

    public static void main(String[] args) {
        boolean ejecutarRotacion = args.length == 0;
        boolean ejecutarAuditoria = args.length == 0;
        boolean forzarRotacion = false;
        long maxBytes = TAMANO_MAX_DEFECTO_BYTES;
        int retencionDias = DIAS_RETENCION_DEFECTO;

        for (String arg : args) {
            if ("--rotar-logs".equals(arg)) {
                ejecutarRotacion = true;
            } else if ("--forzar-rotacion".equals(arg)) {
                ejecutarRotacion = true;
                forzarRotacion = true;
            } else if ("--auditar-inventario".equals(arg)) {
                ejecutarAuditoria = true;
            } else if (arg.startsWith("--max-mb=")) {
                maxBytes = Math.max(1L, Long.parseLong(arg.substring("--max-mb=".length()))) * 1024L * 1024L;
            } else if (arg.startsWith("--retencion-dias=")) {
                retencionDias = Math.max(1, Integer.parseInt(arg.substring("--retencion-dias=".length())));
            }
        }

        System.out.println("=== MANTENIMIENTO SISTEMA SANVAL ===");
        if (ejecutarRotacion) {
            rotarYLimpiarLogs(maxBytes, retencionDias, forzarRotacion);
        }
        if (ejecutarAuditoria) {
            ResultadoAuditoria aud = auditarIntegridadInventario();
            System.out.println("BD disponible        : " + aud.isBdDisponible());
            System.out.println("Sin inventario       : " + aud.getProductosSinInventario());
            System.out.println("Stock negativo       : " + aud.getRegistrosStockNegativo());
            System.out.println("Stock crítico (<=10) : " + aud.getProductosStockCritico());
            System.out.println("Precio inválido      : " + aud.getProductosPrecioInvalido());
            for (String h : aud.getHallazgos()) {
                System.out.println(" - " + h);
            }
        }
    }
}
