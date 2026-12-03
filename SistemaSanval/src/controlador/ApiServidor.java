package controlador;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import dao.MensajeContactoDAO;
import dao.MensajeContactoDAOImpl;
import dao.ProductoDAO;
import dao.ProductoDAOImpl;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import modelo.Conexion;
import modelo.MensajeContacto;
import monitoreo.LoggerSanval;
import monitoreo.MonitorSistema;
import util.ValidadorEntrada;

public class ApiServidor {

    private static final String MODULO = "ApiServidor";
    private static final int PUERTO_DEFECTO = 8080;
    private static final int MAX_CUERPO_BYTES = 32 * 1024;
    private static HttpServer servidorActivo;

    public static void main(String[] args) throws Exception {
        // Asegura que exista la tabla donde se guardan los mensajes de Contacto
        new MensajeContactoDAOImpl().crearTablaSiNoExiste();

        iniciarServidor(PUERTO_DEFECTO);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            detenerServidor();
        }, "sanval-shutdown-hook"));
    }

    /**
     * Crea y configura el servidor HTTP sin iniciarlo (facilita pruebas unitarias e integración).
     */
    public static HttpServer crearServidor(int puerto) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(puerto), 0);
        server.createContext("/Comprar", new ComprarHandler());
        server.createContext("/Contacto", new ContactoHandler());   // recibe el formulario de la web
        server.createContext("/Mensajes", new MensajesHandler());   // panel para que la empresa vea los pedidos
        server.createContext("/Salud", new SaludHandler());         // estado de salud en tiempo real
        server.createContext("/Metricas", new SaludHandler());      // alias para monitoreo de métricas
        server.setExecutor(null);
        return server;
    }

    public static synchronized void iniciarServidor(int puerto) throws IOException {
        servidorActivo = crearServidor(puerto);
        servidorActivo.start();
        int puertoReal = servidorActivo.getAddress().getPort();
        LoggerSanval.info(MODULO, "Servidor API iniciado en el puerto " + puertoReal + ".");
        LoggerSanval.info(MODULO, "Endpoints activos: /Comprar, /Contacto, /Mensajes, /Salud, /Metricas");
        System.out.println("[SISTEMA SANVAL] Esperando compras desde la pagina web...");
        System.out.println("[SISTEMA SANVAL] Mensajes de clientes: http://localhost:" + puertoReal + "/Mensajes");
        System.out.println("[SISTEMA SANVAL] Salud y metricas: http://localhost:" + puertoReal + "/Salud");
    }

    public static synchronized void detenerServidor() {
        if (servidorActivo != null) {
            int puerto = servidorActivo.getAddress().getPort();
            servidorActivo.stop(1);
            servidorActivo = null;
            LoggerSanval.info(MODULO, "Servidor API detenido correctamente (puerto " + puerto + ").");
        }
    }

    static class ComprarHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            long inicio = System.currentTimeMillis();
            int codigoRespuesta = 500;
            try {
                agregarCabecerasCors(t, "POST, OPTIONS");

                if (t.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    codigoRespuesta = 204;
                    t.sendResponseHeaders(204, -1);
                    t.close();
                    return;
                }

                if (!t.getRequestMethod().equalsIgnoreCase("POST")) {
                    codigoRespuesta = 405;
                    LoggerSanval.warn(MODULO, "Método HTTP no permitido en /Comprar: " + t.getRequestMethod());
                    responder(t, 405, "text/plain; charset=UTF-8", "METODO_NO_PERMITIDO");
                    return;
                }

                Map<String, String> params = leerFormulario(t.getRequestURI().getRawQuery());
                String sku = params.get("sku");
                if (!ValidadorEntrada.esSkuValido(sku)) {
                    codigoRespuesta = 400;
                    LoggerSanval.warn(MODULO, "Solicitud /Comprar rechazada por SKU inválido: " + sku);
                    MonitorSistema.obtenerInstancia().registrarCompra(false, sku == null ? "NULL" : sku);
                    responder(t, 400, "text/plain; charset=UTF-8", "SKU_INVALIDO");
                    return;
                }

                int cantidad = 1;
                if (params.containsKey("cantidad")) {
                    try {
                        cantidad = Integer.parseInt(params.get("cantidad").trim());
                    } catch (NumberFormatException e) {
                        codigoRespuesta = 400;
                        LoggerSanval.warn(MODULO, "Cantidad no numérica en /Comprar para SKU " + sku);
                        MonitorSistema.obtenerInstancia().registrarCompra(false, sku);
                        responder(t, 400, "text/plain; charset=UTF-8", "CANTIDAD_INVALIDA");
                        return;
                    }
                    if (cantidad <= 0 || cantidad > 100) {
                        codigoRespuesta = 400;
                        LoggerSanval.warn(MODULO, "Cantidad fuera de rango (1-100) en /Comprar: " + cantidad);
                        MonitorSistema.obtenerInstancia().registrarCompra(false, sku);
                        responder(t, 400, "text/plain; charset=UTF-8", "CANTIDAD_INVALIDA");
                        return;
                    }
                }

                String skuLimpio = sku.trim();
                ProductoDAO dao = new ProductoDAOImpl();
                boolean exito = dao.reducirStock(skuLimpio, cantidad);

                if (exito) {
                    codigoRespuesta = 200;
                    LoggerSanval.info(MODULO, "VENTA EXITOSA desde Web_Sanval: SKU=" + skuLimpio + ", cantidad=" + cantidad);
                    MonitorSistema.obtenerInstancia().registrarCompra(true, skuLimpio);
                    responder(t, 200, "text/plain; charset=UTF-8", "OK");
                } else {
                    boolean bdDisponible = Conexion.verificarConexion();
                    codigoRespuesta = bdDisponible ? 409 : 500;
                    String cuerpo = bdDisponible ? "STOCK_INSUFICIENTE" : "ERROR_BD";
                    MonitorSistema.obtenerInstancia().registrarCompra(false, skuLimpio);
                    if (bdDisponible) {
                        LoggerSanval.warn(MODULO, "Compra rechazada por stock insuficiente o SKU inexistente: " + skuLimpio);
                    } else {
                        LoggerSanval.error(MODULO, "No se pudo procesar compra de " + skuLimpio + " por falta de conexión a SanvalDB.");
                    }
                    responder(t, codigoRespuesta, "text/plain; charset=UTF-8", cuerpo);
                }
            } catch (Exception e) {
                codigoRespuesta = 500;
                LoggerSanval.error(MODULO, "Error inesperado en /Comprar", e);
                responder(t, 500, "text/plain; charset=UTF-8", "ERROR_INTERNO");
            } finally {
                long duracion = System.currentTimeMillis() - inicio;
                MonitorSistema.obtenerInstancia().registrarPeticion("/Comprar", codigoRespuesta, duracion);
            }
        }
    }

    /* ==========================================================
       CONTACTO: recibe los mensajes del formulario y los guarda
       en la tabla MensajeContacto de MySQL.
       ========================================================== */
    static class ContactoHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            long inicio = System.currentTimeMillis();
            int codigoRespuesta = 500;
            try {
                agregarCabecerasCors(t, "POST, OPTIONS");

                if (t.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    codigoRespuesta = 204;
                    t.sendResponseHeaders(204, -1);
                    t.close();
                    return;
                }
                if (!t.getRequestMethod().equalsIgnoreCase("POST")) {
                    codigoRespuesta = 405;
                    LoggerSanval.warn(MODULO, "Método HTTP no permitido en /Contacto: " + t.getRequestMethod());
                    responder(t, 405, "text/plain; charset=UTF-8", "Metodo no permitido");
                    return;
                }

                String cuerpo = leerCuerpoLimitado(t.getRequestBody(), MAX_CUERPO_BYTES);
                if (cuerpo == null) {
                    codigoRespuesta = 413;
                    LoggerSanval.warn(MODULO, "Payload demasiado grande rechazado en /Contacto");
                    responder(t, 413, "text/plain; charset=UTF-8", "PAYLOAD_DEMASIADO_GRANDE");
                    return;
                }

                Map<String, String> datos = leerFormulario(cuerpo);
                String nombre = ValidadorEntrada.recortar(datos.get("nombre"), 100);
                String correo = ValidadorEntrada.recortar(datos.get("correo"), 100);
                String asunto = ValidadorEntrada.recortar(datos.get("asunto"), 150);
                String mensaje = ValidadorEntrada.recortar(datos.get("mensaje"), 5000);

                if (nombre.isEmpty() || asunto.isEmpty() || mensaje.isEmpty()
                        || !ValidadorEntrada.esCorreoValido(correo)) {
                    codigoRespuesta = 400;
                    LoggerSanval.warn(MODULO, "Formulario /Contacto rechazado por datos inválidos (correo=" + correo + ")");
                    responder(t, 400, "text/plain; charset=UTF-8", "DATOS_INVALIDOS");
                    return;
                }

                MensajeContactoDAO dao = new MensajeContactoDAOImpl();
                boolean exito = dao.guardar(new MensajeContacto(nombre, correo, asunto, mensaje));

                codigoRespuesta = exito ? 200 : 500;
                MonitorSistema.obtenerInstancia().registrarContacto(exito);
                responder(t, codigoRespuesta, "text/plain; charset=UTF-8", exito ? "OK" : "ERROR");

                if (exito) {
                    LoggerSanval.info(MODULO, "NUEVO MENSAJE registrado desde Web_Sanval: " + nombre + " <" + correo + "> - " + asunto);
                } else {
                    LoggerSanval.error(MODULO, "No se pudo guardar el mensaje de " + correo + ". Verifica la conexión a MySQL.");
                }
            } catch (Exception e) {
                codigoRespuesta = 500;
                LoggerSanval.error(MODULO, "Error inesperado en /Contacto", e);
                responder(t, 500, "text/plain; charset=UTF-8", "ERROR_INTERNO");
            } finally {
                long duracion = System.currentTimeMillis() - inicio;
                MonitorSistema.obtenerInstancia().registrarPeticion("/Contacto", codigoRespuesta, duracion);
            }
        }
    }

    /* ==========================================================
       MENSAJES: panel web para que la empresa revise los
       pedidos/consultas. Abrir: http://localhost:8080/Mensajes
       Marcar atendido: /Mensajes?atender=ID
       ========================================================== */
    static class MensajesHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            long inicio = System.currentTimeMillis();
            int codigoRespuesta = 200;
            try {
                MensajeContactoDAO dao = new MensajeContactoDAOImpl();

                // Acción para marcar un mensaje como atendido o pendiente
                Map<String, String> params = leerFormulario(t.getRequestURI().getRawQuery());
                try {
                    if (params.containsKey("atender")) {
                        int id = Integer.parseInt(params.get("atender"));
                        if (id > 0) {
                            dao.cambiarEstado(id, "Atendido");
                        } else {
                            LoggerSanval.warn(MODULO, "ID no positivo en /Mensajes?atender=" + id);
                        }
                        codigoRespuesta = 303;
                        redirigir(t);
                        return;
                    }
                    if (params.containsKey("pendiente")) {
                        int id = Integer.parseInt(params.get("pendiente"));
                        if (id > 0) {
                            dao.cambiarEstado(id, "Pendiente");
                        } else {
                            LoggerSanval.warn(MODULO, "ID no positivo en /Mensajes?pendiente=" + id);
                        }
                        codigoRespuesta = 303;
                        redirigir(t);
                        return;
                    }
                } catch (NumberFormatException e) {
                    LoggerSanval.warn(MODULO, "Parámetro ID inválido en /Mensajes: " + t.getRequestURI().getRawQuery());
                }

                List<MensajeContacto> lista = dao.listar();
                long pendientes = lista.stream().filter(m -> "Pendiente".equals(m.getEstado())).count();
                SimpleDateFormat formato = new SimpleDateFormat("dd/MM/yyyy HH:mm");

                StringBuilder html = new StringBuilder();
                html.append("<!DOCTYPE html><html lang='es'><head><meta charset='UTF-8'>")
                    .append("<meta http-equiv='refresh' content='60'>")
                    .append("<title>Sanval | Mensajes de clientes</title><style>")
                    .append("body{font-family:Poppins,Arial,sans-serif;background:#111;color:#eee;margin:0;padding:30px 5%;}")
                    .append("h1{margin:0 0 5px;} h1 span{color:#cc0000;} .sub{color:#aaa;margin-bottom:25px;}")
                    .append("table{width:100%;border-collapse:collapse;background:#1b1d22;}")
                    .append("th,td{padding:12px;border-bottom:1px solid #333;text-align:left;vertical-align:top;}")
                    .append("th{background:#cc0000;color:#fff;} td.msg{white-space:pre-wrap;max-width:420px;}")
                    .append(".Pendiente{color:#ffb300;font-weight:bold;} .Atendido{color:#4caf50;font-weight:bold;}")
                    .append("a.btn{color:#fff;background:#333;padding:6px 10px;border-radius:4px;text-decoration:none;font-size:13px;}")
                    .append("a.btn:hover{background:#cc0000;} a{color:#ff6666;}")
                    .append("</style></head><body>")
                    .append("<h1>SANVAL <span>S.A.C.</span> - Mensajes de clientes</h1>")
                    .append("<div class='sub'>Total: ").append(lista.size())
                    .append(" | Pendientes: <b class='Pendiente'>").append(pendientes).append("</b>")
                    .append(" | <a href='/Salud' target='_blank'>Ver salud del sistema</a>")
                    .append(" | La página se actualiza cada 60 segundos.</div>");

                if (lista.isEmpty()) {
                    html.append("<p>Aún no hay mensajes. Cuando un cliente envíe el formulario de Contacto aparecerá aquí.</p>");
                } else {
                    html.append("<table><tr><th>#</th><th>Fecha</th><th>Cliente</th><th>Asunto</th><th>Mensaje</th><th>Estado</th><th>Acción</th></tr>");
                    for (MensajeContacto m : lista) {
                        String correo = escapar(m.getCorreo());
                        html.append("<tr>")
                            .append("<td>").append(m.getIdMensaje()).append("</td>")
                            .append("<td>").append(m.getFechaEnvio() == null ? "-" : formato.format(m.getFechaEnvio())).append("</td>")
                            .append("<td><b>").append(escapar(m.getNombre())).append("</b><br>")
                            .append("<a href='mailto:").append(correo).append("'>").append(correo).append("</a></td>")
                            .append("<td>").append(escapar(m.getAsunto())).append("</td>")
                            .append("<td class='msg'>").append(escapar(m.getMensaje())).append("</td>")
                            .append("<td class='").append(escapar(m.getEstado())).append("'>").append(escapar(m.getEstado())).append("</td>")
                            .append("<td>");
                        if ("Pendiente".equals(m.getEstado())) {
                            html.append("<a class='btn' href='/Mensajes?atender=").append(m.getIdMensaje()).append("'>Marcar atendido</a>");
                        } else {
                            html.append("<a class='btn' href='/Mensajes?pendiente=").append(m.getIdMensaje()).append("'>Volver a pendiente</a>");
                        }
                        html.append("</td></tr>");
                    }
                    html.append("</table>");
                }
                html.append("</body></html>");

                LoggerSanval.info(MODULO, "Panel /Mensajes consultado (" + lista.size() + " mensajes)");
                responder(t, 200, "text/html; charset=UTF-8", html.toString());
            } catch (Exception e) {
                codigoRespuesta = 500;
                LoggerSanval.error(MODULO, "Error inesperado en /Mensajes", e);
                responder(t, 500, "text/plain; charset=UTF-8", "ERROR_INTERNO");
            } finally {
                long duracion = System.currentTimeMillis() - inicio;
                MonitorSistema.obtenerInstancia().registrarPeticion("/Mensajes", codigoRespuesta, duracion);
            }
        }
    }

    /* ==========================================================
       SALUD / METRICAS: expone estado de conexión a SanvalDB
       y métricas del sistema en formato JSON.
       ========================================================== */
    static class SaludHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            long inicio = System.currentTimeMillis();
            int codigoRespuesta = 200;
            try {
                agregarCabecerasCors(t, "GET, OPTIONS");

                if (t.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    codigoRespuesta = 204;
                    t.sendResponseHeaders(204, -1);
                    t.close();
                    return;
                }
                if (!t.getRequestMethod().equalsIgnoreCase("GET")) {
                    codigoRespuesta = 405;
                    responder(t, 405, "application/json; charset=UTF-8", "{\"error\":\"Metodo no permitido\"}");
                    return;
                }

                String json = MonitorSistema.obtenerInstancia().obtenerMetricasJson();
                responder(t, 200, "application/json; charset=UTF-8", json);
            } catch (Exception e) {
                codigoRespuesta = 500;
                LoggerSanval.error(MODULO, "Error al consultar endpoint de salud", e);
                responder(t, 500, "application/json; charset=UTF-8", "{\"estado\":\"ERROR\"}");
            } finally {
                long duracion = System.currentTimeMillis() - inicio;
                MonitorSistema.obtenerInstancia().registrarPeticion(t.getRequestURI().getPath(), codigoRespuesta, duracion);
            }
        }
    }

    /* ------------------ Utilidades ------------------ */

    private static void agregarCabecerasCors(HttpExchange t, String metodosPermitidos) {
        t.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        t.getResponseHeaders().set("Access-Control-Allow-Methods", metodosPermitidos);
        t.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    public static Map<String, String> leerFormulario(String texto) {
        Map<String, String> mapa = new HashMap<>();
        if (texto == null || texto.isEmpty()) {
            return mapa;
        }
        for (String par : texto.split("&")) {
            int i = par.indexOf('=');
            if (i <= 0) {
                continue;
            }
            try {
                String clave = URLDecoder.decode(par.substring(0, i), StandardCharsets.UTF_8);
                String valor = URLDecoder.decode(par.substring(i + 1), StandardCharsets.UTF_8);
                mapa.put(clave, valor);
            } catch (IllegalArgumentException ignored) {
                // Parámetro mal codificado ignorado de forma segura
            }
        }
        return mapa;
    }

    private static String leerCuerpoLimitado(InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[1024];
        int total = 0;
        int leidos;
        while ((leidos = is.read(chunk)) != -1) {
            total += leidos;
            if (total > maxBytes) {
                return null;
            }
            buffer.write(chunk, 0, leidos);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    // Evita que un mensaje con código HTML rompa o ataque el panel
    private static String escapar(String s) {
        return ValidadorEntrada.escaparHtml(s);
    }

    private static void responder(HttpExchange t, int codigo, String tipo, String cuerpo) throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        t.getResponseHeaders().set("Content-Type", tipo);
        t.sendResponseHeaders(codigo, bytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void redirigir(HttpExchange t) throws IOException {
        t.getResponseHeaders().set("Location", "/Mensajes");
        t.sendResponseHeaders(303, -1);
        t.close();
    }
}
