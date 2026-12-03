package monitoreo;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import util.ValidadorEntrada;

/**
 * Utilidad de logging estructurado para el Sistema Sanval.
 * Registra eventos con niveles INFO, WARN y ERROR tanto en consola como en
 * el archivo logs/sanval_sistema.log.
 */
public final class LoggerSanval {

    public enum Nivel {
        INFO,
        WARN,
        ERROR
    }

    private static final DateTimeFormatter FORMATO_FECHA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Object BLOQUEO_ESCRITURA = new Object();

    private LoggerSanval() {
    }

    /**
     * Resuelve la ruta del archivo de log asegurando consistencia sin importar si
     * la aplicación se inicia desde la raíz del repositorio o desde SistemaSanval/.
     */
    public static Path obtenerRutaArchivoLog() {
        String rutaPersonalizada = System.getProperty("sanval.log.file");
        if (rutaPersonalizada != null && !rutaPersonalizada.trim().isEmpty()) {
            return Paths.get(rutaPersonalizada.trim()).toAbsolutePath().normalize();
        }
        return resolverDirectorioRaizProyecto().resolve("logs").resolve("sanval_sistema.log");
    }

    /**
     * Resuelve la carpeta raíz del proyecto (donde coexisten SistemaSanval y Web_Sanval).
     */
    public static Path resolverDirectorioRaizProyecto() {
        Path actual = Paths.get("").toAbsolutePath().normalize();
        if (Files.isDirectory(actual.resolve("SistemaSanval")) && Files.isDirectory(actual.resolve("Web_Sanval"))) {
            return actual;
        }
        Path padre = actual.getParent();
        if (padre != null && Files.isDirectory(padre.resolve("SistemaSanval")) && Files.isDirectory(padre.resolve("Web_Sanval"))) {
            return padre;
        }
        return actual;
    }

    public static void info(String modulo, String mensaje) {
        registrar(Nivel.INFO, modulo, mensaje, null);
    }

    public static void warn(String modulo, String mensaje) {
        registrar(Nivel.WARN, modulo, mensaje, null);
    }

    public static void error(String modulo, String mensaje) {
        registrar(Nivel.ERROR, modulo, mensaje, null);
    }

    public static void error(String modulo, String mensaje, Throwable excepcion) {
        registrar(Nivel.ERROR, modulo, mensaje, excepcion);
    }

    /**
     * Escribe una entrada estructurada en consola y en logs/sanval_sistema.log.
     */
    public static void registrar(Nivel nivel, String modulo, String mensaje, Throwable excepcion) {
        String fecha = LocalDateTime.now().format(FORMATO_FECHA);
        String moduloSeguro = ValidadorEntrada.limpiarParaLog(modulo == null || modulo.isEmpty() ? "Sistema" : modulo);
        String mensajeSeguro = ValidadorEntrada.limpiarParaLog(mensaje == null ? "" : mensaje);

        StringBuilder linea = new StringBuilder();
        linea.append(fecha)
             .append(" | ")
             .append(String.format("%-5s", nivel.name()))
             .append(" | ")
             .append(String.format("%-22s", moduloSeguro))
             .append(" | ")
             .append(mensajeSeguro);

        if (excepcion != null) {
            String detalleEx = ValidadorEntrada.limpiarParaLog(excepcion.getMessage());
            linea.append(" | excepcion=")
                 .append(excepcion.getClass().getSimpleName())
                 .append(": ")
                 .append(detalleEx);
        }

        String textoFinal = linea.toString();

        synchronized (BLOQUEO_ESCRITURA) {
            if (nivel == Nivel.ERROR) {
                System.err.println(textoFinal);
            } else {
                System.out.println(textoFinal);
            }
            escribirEnArchivo(textoFinal);
        }

        if (nivel == Nivel.WARN) {
            MonitorSistema.obtenerInstancia().registrarAdvertencia(moduloSeguro, mensajeSeguro);
        } else if (nivel == Nivel.ERROR) {
            MonitorSistema.obtenerInstancia().registrarError(moduloSeguro, mensajeSeguro);
        }
    }

    private static void escribirEnArchivo(String linea) {
        Path rutaLog = obtenerRutaArchivoLog();
        try {
            Path carpeta = rutaLog.getParent();
            if (carpeta != null && !Files.exists(carpeta)) {
                Files.createDirectories(carpeta);
            }
            try (BufferedWriter bw = Files.newBufferedWriter(
                    rutaLog,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND)) {
                bw.write(linea);
                bw.newLine();
            }
        } catch (IOException e) {
            System.err.println("[LOGGER FALLBACK] No se pudo escribir en " + rutaLog + ": " + e.getMessage());
        }
    }
}
