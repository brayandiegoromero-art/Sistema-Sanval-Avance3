package util;

import java.util.regex.Pattern;

/**
 * Utilidad centralizada para validación y sanitización de entradas de usuario
 * en el API HTTP, capa DAO y formulario administrativo.
 */
public final class ValidadorEntrada {

    private static final Pattern PATRON_SKU = Pattern.compile("^[A-Za-z0-9_-]{2,20}$");
    private static final Pattern PATRON_CORREO = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private ValidadorEntrada() {
    }

    /**
     * Verifica que una cadena no sea nula, contenga texto visible y no exceda la longitud máxima.
     */
    public static boolean esTextoValido(String valor, int maxLongitud) {
        if (valor == null) {
            return false;
        }
        String limpio = valor.trim();
        return !limpio.isEmpty() && limpio.length() <= maxLongitud;
    }

    /**
     * Valida el formato seguro del código SKU (2 a 20 caracteres alfanuméricos, guiones o guiones bajos).
     */
    public static boolean esSkuValido(String sku) {
        if (sku == null) {
            return false;
        }
        return PATRON_SKU.matcher(sku.trim()).matches();
    }

    /**
     * Valida que la talla no sea nula, vacía ni supere 10 caracteres.
     */
    public static boolean esTallaValida(String talla) {
        return esTextoValido(talla, 10);
    }

    /**
     * Valida que el stock sea un entero mayor o igual a cero.
     */
    public static boolean esStockValido(int stock) {
        return stock >= 0;
    }

    /**
     * Valida que una cantidad de movimiento/venta sea estrictamente positiva.
     */
    public static boolean esCantidadPositiva(int cantidad) {
        return cantidad > 0;
    }

    /**
     * Valida que el precio unitario sea un número finito no negativo.
     */
    public static boolean esPrecioValido(double precio) {
        return !Double.isNaN(precio) && !Double.isInfinite(precio) && precio >= 0.0;
    }

    /**
     * Valida el formato de correo electrónico y su longitud máxima en BD (100 caracteres).
     */
    public static boolean esCorreoValido(String correo) {
        if (correo == null) {
            return false;
        }
        String limpio = correo.trim();
        return limpio.length() <= 100 && PATRON_CORREO.matcher(limpio).matches();
    }

    /**
     * Valida contra lista blanca los estados permitidos para mensajes de contacto.
     */
    public static boolean esEstadoMensajeValido(String estado) {
        return "Pendiente".equals(estado) || "Atendido".equals(estado);
    }

    /**
     * Recorta espacios extremos y trunca la cadena a la longitud máxima permitida.
     */
    public static String recortar(String valor, int max) {
        if (valor == null) {
            return "";
        }
        String limpio = valor.trim();
        return limpio.length() > max ? limpio.substring(0, max) : limpio;
    }

    /**
     * Escapa caracteres HTML especiales para prevenir ataques XSS en vistas web.
     */
    public static String escaparHtml(String texto) {
        if (texto == null) {
            return "";
        }
        return texto.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    /**
     * Elimina saltos de línea y caracteres de control para prevenir Log Injection (CWE-117).
     */
    public static String limpiarParaLog(String texto) {
        if (texto == null) {
            return "";
        }
        return texto.replace("\r", " ")
                .replace("\n", " ")
                .replace("\t", " ")
                .replaceAll("[\\p{Cntrl}]", "");
    }
}
