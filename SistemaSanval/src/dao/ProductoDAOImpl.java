package dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import modelo.Conexion;
import modelo.Producto;
import monitoreo.LoggerSanval;
import monitoreo.MonitorSistema;
import util.ValidadorEntrada;

public class ProductoDAOImpl implements ProductoDAO {

    private static final String MODULO = "ProductoDAO";

    @Override
    public boolean registrar(Producto producto) {
        if (producto == null
                || !ValidadorEntrada.esSkuValido(producto.getCodigoSKU())
                || !ValidadorEntrada.esTextoValido(producto.getDescripcion(), 100)
                || !ValidadorEntrada.esTallaValida(producto.getTalla())
                || !ValidadorEntrada.esStockValido(producto.getStock())
                || !ValidadorEntrada.esPrecioValido(producto.getPrecioUnitario())) {
            LoggerSanval.warn(MODULO, "Intento de registro rechazado por datos inválidos.");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REGISTRAR", false);
            return false;
        }

        String skuLimpio = producto.getCodigoSKU().trim().toUpperCase();
        String descripcionLimpia = ValidadorEntrada.recortar(producto.getDescripcion(), 100);
        String tallaLimpia = ValidadorEntrada.recortar(producto.getTalla(), 10);

        String sqlProducto = "INSERT INTO Producto (codigoSKU, descripcion, idCategoria, talla, color, precioUnitario, estado) VALUES (?, ?, ?, ?, ?, ?, ?)";
        String sqlInventario = "INSERT INTO Inventario (idProducto, cantidadActual, ubicacion) VALUES (?, ?, ?)";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REGISTRAR", false);
            return false;
        }

        try {
            con.setAutoCommit(false);

            int idCategoria = producto.getIdCategoria() > 0 ? producto.getIdCategoria() : inferirCategoria(skuLimpio);
            String color = ValidadorEntrada.esTextoValido(producto.getColor(), 30) ? producto.getColor().trim() : "Negro";
            double precio = producto.getPrecioUnitario() > 0 ? producto.getPrecioUnitario() : 45.00;
            String estado = ValidadorEntrada.esTextoValido(producto.getEstado(), 20) ? producto.getEstado().trim() : "Activo";
            int stockInicial = producto.getStock();

            int idGenerado = -1;
            try (PreparedStatement psProd = con.prepareStatement(sqlProducto, Statement.RETURN_GENERATED_KEYS)) {
                psProd.setString(1, skuLimpio);
                psProd.setString(2, descripcionLimpia);
                psProd.setInt(3, idCategoria);
                psProd.setString(4, tallaLimpia);
                psProd.setString(5, color);
                psProd.setDouble(6, precio);
                psProd.setString(7, estado);
                psProd.executeUpdate();

                try (ResultSet rsKeys = psProd.getGeneratedKeys()) {
                    if (rsKeys.next()) {
                        idGenerado = rsKeys.getInt(1);
                    }
                }
            }

            if (idGenerado <= 0) {
                con.rollback();
                LoggerSanval.error(MODULO, "No se obtuvo el ID generado al registrar SKU " + skuLimpio);
                MonitorSistema.obtenerInstancia().registrarOperacionCrud("REGISTRAR", false);
                return false;
            }

            try (PreparedStatement psInv = con.prepareStatement(sqlInventario)) {
                psInv.setInt(1, idGenerado);
                psInv.setInt(2, stockInicial);
                psInv.setString(3, "Almacén General");
                psInv.executeUpdate();
            }

            con.commit();
            LoggerSanval.info(MODULO, "Producto registrado correctamente: SKU=" + skuLimpio + ", stockInicial=" + stockInicial);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REGISTRAR", true);
            return true;

        } catch (SQLException e) {
            try {
                con.rollback();
            } catch (SQLException ex) {
                LoggerSanval.error(MODULO, "Error en rollback al registrar SKU " + skuLimpio, ex);
            }
            LoggerSanval.error(MODULO, "No se pudo registrar el producto SKU " + skuLimpio, e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REGISTRAR", false);
            return false;
        } finally {
            try {
                con.setAutoCommit(true);
                con.close();
            } catch (SQLException e) {
                LoggerSanval.error(MODULO, "Error al cerrar conexión tras registrar", e);
            }
        }
    }

    @Override
    public List<Producto> listar() {
        List<Producto> lista = new ArrayList<>();
        String sql = "SELECT p.idProducto, p.codigoSKU, p.descripcion, p.idCategoria, p.talla, p.color, "
                + "p.precioUnitario, p.estado, COALESCE(i.cantidadActual, 0) AS stock "
                + "FROM Producto p "
                + "LEFT JOIN Inventario i ON p.idProducto = i.idProducto "
                + "ORDER BY p.idProducto ASC";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("LISTAR", false);
            return lista;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                Producto prod = new Producto();
                prod.setIdProducto(rs.getInt("idProducto"));
                prod.setCodigoSKU(rs.getString("codigoSKU"));
                prod.setDescripcion(rs.getString("descripcion"));
                prod.setIdCategoria(rs.getInt("idCategoria"));
                prod.setTalla(rs.getString("talla"));
                prod.setColor(rs.getString("color"));
                prod.setPrecioUnitario(rs.getDouble("precioUnitario"));
                prod.setEstado(rs.getString("estado"));
                prod.setStock(rs.getInt("stock"));
                lista.add(prod);
            }
            LoggerSanval.info(MODULO, "Consulta de inventario ejecutada (" + lista.size() + " productos).");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("LISTAR", true);
        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "No se pudo listar el inventario", e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("LISTAR", false);
        }
        return lista;
    }

    @Override
    public boolean reducirStock(String sku, int cantidadRestar) {
        if (!ValidadorEntrada.esSkuValido(sku) || !ValidadorEntrada.esCantidadPositiva(cantidadRestar)) {
            LoggerSanval.warn(MODULO, "Solicitud inválida al reducir stock (sku=" + sku + ", cantidad=" + cantidadRestar + ")");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REDUCIR_STOCK", false);
            return false;
        }

        String skuLimpio = sku.trim();
        String sqlActualizar = "UPDATE Inventario i "
                + "INNER JOIN Producto p ON i.idProducto = p.idProducto "
                + "SET i.cantidadActual = i.cantidadActual - ? "
                + "WHERE p.codigoSKU = ? AND i.cantidadActual >= ?";
        String sqlConsultar = "SELECT i.cantidadActual FROM Producto p "
                + "LEFT JOIN Inventario i ON p.idProducto = i.idProducto "
                + "WHERE p.codigoSKU = ?";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REDUCIR_STOCK", false);
            return false;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sqlActualizar)) {

            ps.setInt(1, cantidadRestar);
            ps.setString(2, skuLimpio);
            ps.setInt(3, cantidadRestar);

            int filasAfectadas = ps.executeUpdate();
            if (filasAfectadas > 0) {
                LoggerSanval.info(MODULO, "Stock descontado: SKU=" + skuLimpio + ", cantidad=" + cantidadRestar);
                MonitorSistema.obtenerInstancia().registrarOperacionCrud("REDUCIR_STOCK", true);
                return true;
            }

            // Diagnóstico preciso para diferenciar SKU inexistente vs stock insuficiente
            try (PreparedStatement psDiag = c.prepareStatement(sqlConsultar)) {
                psDiag.setString(1, skuLimpio);
                try (ResultSet rs = psDiag.executeQuery()) {
                    if (!rs.next()) {
                        LoggerSanval.warn(MODULO, "SKU no encontrado al intentar descontar stock: " + skuLimpio);
                    } else {
                        int stockActual = rs.getInt("cantidadActual");
                        LoggerSanval.warn(MODULO, "Stock insuficiente para SKU=" + skuLimpio
                                + " (stockActual=" + stockActual + ", solicitado=" + cantidadRestar + ")");
                    }
                }
            }
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REDUCIR_STOCK", false);
            return false;

        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "Error SQL al reducir stock de SKU " + skuLimpio, e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("REDUCIR_STOCK", false);
            return false;
        }
    }

    @Override
    public boolean actualizarStock(String sku, int nuevoStock) {
        if (!ValidadorEntrada.esSkuValido(sku) || !ValidadorEntrada.esStockValido(nuevoStock)) {
            LoggerSanval.warn(MODULO, "Parámetros inválidos al actualizar stock (sku=" + sku + ", nuevoStock=" + nuevoStock + ")");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ACTUALIZAR_STOCK", false);
            return false;
        }

        String skuLimpio = sku.trim();
        String sqlUpdate = "UPDATE Inventario SET cantidadActual = ? "
                + "WHERE idProducto = (SELECT idProducto FROM Producto WHERE codigoSKU = ?)";
        String sqlBuscarProducto = "SELECT idProducto FROM Producto WHERE codigoSKU = ?";
        String sqlInsertarInventario = "INSERT INTO Inventario (idProducto, cantidadActual, ubicacion) VALUES (?, ?, 'Almacén General')";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ACTUALIZAR_STOCK", false);
            return false;
        }

        try (Connection c = con;
             PreparedStatement ps = c.prepareStatement(sqlUpdate)) {

            ps.setInt(1, nuevoStock);
            ps.setString(2, skuLimpio);

            int filasAfectadas = ps.executeUpdate();
            if (filasAfectadas > 0) {
                LoggerSanval.info(MODULO, "Stock actualizado: SKU=" + skuLimpio + ", nuevoStock=" + nuevoStock);
                MonitorSistema.obtenerInstancia().registrarOperacionCrud("ACTUALIZAR_STOCK", true);
                return true;
            }

            // Si el producto existe pero aún no tenía registro en Inventario, lo creamos
            try (PreparedStatement psProd = c.prepareStatement(sqlBuscarProducto)) {
                psProd.setString(1, skuLimpio);
                try (ResultSet rs = psProd.executeQuery()) {
                    if (rs.next()) {
                        int idProducto = rs.getInt("idProducto");
                        try (PreparedStatement psInv = c.prepareStatement(sqlInsertarInventario)) {
                            psInv.setInt(1, idProducto);
                            psInv.setInt(2, nuevoStock);
                            boolean creado = psInv.executeUpdate() > 0;
                            if (creado) {
                                LoggerSanval.info(MODULO, "Registro de inventario inicializado: SKU=" + skuLimpio + ", stock=" + nuevoStock);
                            }
                            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ACTUALIZAR_STOCK", creado);
                            return creado;
                        }
                    }
                }
            }

            LoggerSanval.warn(MODULO, "No existe producto con SKU=" + skuLimpio + " para actualizar stock.");
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ACTUALIZAR_STOCK", false);
            return false;

        } catch (SQLException e) {
            LoggerSanval.error(MODULO, "Error SQL al modificar el stock de SKU " + skuLimpio, e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ACTUALIZAR_STOCK", false);
            return false;
        }
    }

    @Override
    public boolean eliminar(String sku) {
        if (!ValidadorEntrada.esSkuValido(sku)) {
            LoggerSanval.warn(MODULO, "SKU inválido recibido al intentar eliminar producto: " + sku);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ELIMINAR", false);
            return false;
        }

        String skuLimpio = sku.trim();
        String sqlObtenerId = "SELECT idProducto FROM Producto WHERE codigoSKU = ?";
        String sqlEliminarMovimientos = "DELETE FROM Movimiento WHERE idProducto = ?";
        String sqlEliminarInventario = "DELETE FROM Inventario WHERE idProducto = ?";
        String sqlEliminarProducto = "DELETE FROM Producto WHERE idProducto = ?";

        Connection con = Conexion.conectar();
        if (con == null) {
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ELIMINAR", false);
            return false;
        }

        try {
            con.setAutoCommit(false);

            int idProducto = -1;
            try (PreparedStatement psId = con.prepareStatement(sqlObtenerId)) {
                psId.setString(1, skuLimpio);
                try (ResultSet rs = psId.executeQuery()) {
                    if (rs.next()) {
                        idProducto = rs.getInt("idProducto");
                    }
                }
            }

            if (idProducto == -1) {
                con.rollback();
                LoggerSanval.warn(MODULO, "No se encontró el SKU=" + skuLimpio + " para eliminar.");
                MonitorSistema.obtenerInstancia().registrarOperacionCrud("ELIMINAR", false);
                return false;
            }

            try (PreparedStatement psMov = con.prepareStatement(sqlEliminarMovimientos)) {
                psMov.setInt(1, idProducto);
                psMov.executeUpdate();
            }

            try (PreparedStatement psInv = con.prepareStatement(sqlEliminarInventario)) {
                psInv.setInt(1, idProducto);
                psInv.executeUpdate();
            }

            int filasEliminadas;
            try (PreparedStatement psProd = con.prepareStatement(sqlEliminarProducto)) {
                psProd.setInt(1, idProducto);
                filasEliminadas = psProd.executeUpdate();
            }

            con.commit();
            boolean eliminado = filasEliminadas > 0;
            if (eliminado) {
                LoggerSanval.info(MODULO, "Producto eliminado correctamente: SKU=" + skuLimpio);
            }
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ELIMINAR", eliminado);
            return eliminado;

        } catch (SQLException e) {
            try {
                con.rollback();
            } catch (SQLException ex) {
                LoggerSanval.error(MODULO, "Error en rollback al eliminar SKU " + skuLimpio, ex);
            }
            LoggerSanval.error(MODULO, "No se pudo eliminar el producto SKU " + skuLimpio, e);
            MonitorSistema.obtenerInstancia().registrarOperacionCrud("ELIMINAR", false);
            return false;
        } finally {
            try {
                con.setAutoCommit(true);
                con.close();
            } catch (SQLException e) {
                LoggerSanval.error(MODULO, "Error al cerrar conexión tras eliminar", e);
            }
        }
    }

    private int inferirCategoria(String sku) {
        if (sku == null) {
            return 1;
        }
        String upper = sku.trim().toUpperCase();
        if (upper.startsWith("SOM")) {
            return 3;
        }
        if (upper.startsWith("ACC")) {
            return 4;
        }
        return 1;
    }
}
