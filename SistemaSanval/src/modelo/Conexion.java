package modelo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import monitoreo.LoggerSanval;

public class Conexion {

    private static final String URL_DEFECTO = "jdbc:mysql://localhost:3306/SanvalDB?useSSL=false&serverTimezone=UTC";
    private static final String USER_DEFECTO = "root";
    private static final String PASSWORD_DEFECTO = "";

    private static String obtenerConfiguracion(String propiedadSistema, String variableEntorno, String valorDefecto) {
        String prop = System.getProperty(propiedadSistema);
        if (prop != null && !prop.trim().isEmpty()) {
            return prop.trim();
        }
        String env = System.getenv(variableEntorno);
        if (env != null && !env.trim().isEmpty()) {
            return env.trim();
        }
        return valorDefecto;
    }

    public static String getUrl() {
        return obtenerConfiguracion("sanval.db.url", "SANVAL_DB_URL", URL_DEFECTO);
    }

    public static String getUsuario() {
        return obtenerConfiguracion("sanval.db.user", "SANVAL_DB_USER", USER_DEFECTO);
    }

    private static String getPassword() {
        return obtenerConfiguracion("sanval.db.password", "SANVAL_DB_PASSWORD", PASSWORD_DEFECTO);
    }

    /**
     * Abre una conexión JDBC a SanvalDB registrando el resultado en LoggerSanval.
     */
    public static Connection conectar() {
        Connection conexion = null;
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
            conexion = DriverManager.getConnection(getUrl(), getUsuario(), getPassword());
            LoggerSanval.info("Conexion", "Conexion exitosa a la base de datos SanvalDB.");
        } catch (ClassNotFoundException | SQLException e) {
            LoggerSanval.error("Conexion", "Error de conexion a SanvalDB", e);
        }
        return conexion;
    }

    /**
     * Abre una conexión JDBC sin generar registros INFO repetitivos (útil para chequeos de salud).
     */
    public static Connection conectarSilencioso() {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
            return DriverManager.getConnection(getUrl(), getUsuario(), getPassword());
        } catch (ClassNotFoundException | SQLException e) {
            return null;
        }
    }

    /**
     * Comprueba si la base de datos SanvalDB responde correctamente sin dejar conexiones abiertas.
     */
    public static boolean verificarConexion() {
        try (Connection con = conectarSilencioso()) {
            return con != null && !con.isClosed();
        } catch (SQLException e) {
            return false;
        }
    }

    // Método rápido para probar la conexión directamente ejecutando este archivo
    public static void main(String[] args) {
        try (Connection con = conectar()) {
            if (con != null) {
                LoggerSanval.info("Conexion", "Prueba directa de conexion completada.");
            }
        } catch (SQLException e) {
            LoggerSanval.error("Conexion", "Error al cerrar conexion de prueba", e);
        }
    }
}
