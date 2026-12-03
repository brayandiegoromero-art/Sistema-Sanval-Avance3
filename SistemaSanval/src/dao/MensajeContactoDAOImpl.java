package dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import modelo.Conexion;
import modelo.MensajeContacto;
import monitoreo.LoggerSanval;
import monitoreo.MonitorSistema;
import util.ValidadorEntrada;

public class MensajeContactoDAOImpl implements MensajeContactoDAO {

    private static final String MODULO = "MensajeContactoDAO";

    @Override
    public void crearTablaSiNoExiste() {
        String sql = "CREATE TABLE IF NOT EXISTS MensajeContacto ("
                + " idMensaje INT AUTO_INCREMENT PRIMARY KEY,"
                + " nombre VARCHAR(100) NOT NULL,"
                + " correo VARCHAR(100) NOT NULL,"
                + " asunto VARCHAR(150) NOT NULL,"
                + " mensaje TEXT NOT NULL,"
                + " fechaEnvio DATETIME DEFAULT CURRENT_TIMESTAMP,"
                + " estado VARCHAR(20) DEFAULT 'Pendiente'"
                + ")";

        Connection con = Conexion.conectar();
        if (con == null) {
            LoggerSanval.warn(MODULO, "No se pudo verificar la tabla MensajeContacto porque SanvalDB no está disponible.");
            return;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.execute();
            LoggerSanval.info(MODULO, "Tabla MensajeContacto verificada/lista en SanvalDB.");
        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "No se pudo crear la tabla MensajeContacto", e);
        }
    }

    @Override
    public boolean guardar(MensajeContacto m) {
        if (m == null
                || !ValidadorEntrada.esTextoValido(m.getNombre(), 100)
                || !ValidadorEntrada.esCorreoValido(m.getCorreo())
                || !ValidadorEntrada.esTextoValido(m.getAsunto(), 150)
                || !ValidadorEntrada.esTextoValido(m.getMensaje(), 5000)) {
            LoggerSanval.warn(MODULO, "Mensaje de contacto rechazado por datos inválidos.");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("GUARDAR_MENSAJE", false);
            return false;
        }

        String estadoSeguro = ValidadorEntrada.esEstadoMensajeValido(m.getEstado()) ? m.getEstado() : "Pendiente";
        String sql = "INSERT INTO MensajeContacto (nombre, correo, asunto, mensaje, estado) VALUES (?, ?, ?, ?, ?)";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("GUARDAR_MENSAJE", false);
            return false;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sql)) {

            ps.setString(1, ValidadorEntrada.recortar(m.getNombre(), 100));
            ps.setString(2, ValidadorEntrada.recortar(m.getCorreo(), 100));
            ps.setString(3, ValidadorEntrada.recortar(m.getAsunto(), 150));
            ps.setString(4, ValidadorEntrada.recortar(m.getMensaje(), 5000));
            ps.setString(5, estadoSeguro);

            boolean guardado = ps.executeUpdate() > 0;
            if (guardado) {
                LoggerSanval.info(MODULO, "Mensaje guardado de " + m.getCorreo().trim() + " (" + m.getAsunto().trim() + ")");
            }
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("GUARDAR_MENSAJE", guardado);
            return guardado;

        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "No se pudo guardar el mensaje de contacto", e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("GUARDAR_MENSAJE", false);
            return false;
        }
    }

    @Override
    public List<MensajeContacto> listar() {
        List<MensajeContacto> lista = new ArrayList<>();
        String sql = "SELECT idMensaje, nombre, correo, asunto, mensaje, fechaEnvio, estado FROM MensajeContacto ORDER BY fechaEnvio DESC";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("LISTAR_MENSAJES", false);
            return lista;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                MensajeContacto m = new MensajeContacto();
                m.setIdMensaje(rs.getInt("idMensaje"));
                m.setNombre(rs.getString("nombre"));
                m.setCorreo(rs.getString("correo"));
                m.setAsunto(rs.getString("asunto"));
                m.setMensaje(rs.getString("mensaje"));
                m.setFechaEnvio(rs.getTimestamp("fechaEnvio"));
                m.setEstado(rs.getString("estado"));
                lista.add(m);
            }
            LoggerSanval.info(MODULO, "Listado de mensajes consultado (" + lista.size() + " registros).");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("LISTAR_MENSAJES", true);
        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "No se pudo listar los mensajes", e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("LISTAR_MENSAJES", false);
        }
        return lista;
    }

    @Override
    public boolean cambiarEstado(int idMensaje, String estado) {
        if (idMensaje <= 0 || !ValidadorEntrada.esEstadoMensajeValido(estado)) {
            LoggerSanval.warn(MODULO, "Cambio de estado rechazado (id=" + idMensaje + ", estado=" + estado + ")");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("CAMBIAR_ESTADO_MENSAJE", false);
            return false;
        }

        String sql = "UPDATE MensajeContacto SET estado = ? WHERE idMensaje = ?";
        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("CAMBIAR_ESTADO_MENSAJE", false);
            return false;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sql)) {

            ps.setString(1, estado);
            ps.setInt(2, idMensaje);
            boolean actualizado = ps.executeUpdate() > 0;
            if (actualizado) {
                LoggerSanval.info(MODULO, "Mensaje #" + idMensaje + " actualizado a estado=" + estado);
            } else {
                LoggerSanval.warn(MODULO, "No se encontró el mensaje #" + idMensaje + " para actualizar estado.");
            }
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("CAMBIAR_ESTADO_MENSAJE", actualizado);
            return actualizado;

        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "No se pudo actualizar el estado del mensaje #" + idMensaje, e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("CAMBIAR_ESTADO_MENSAJE", false);
            return false;
        }
    }
}
