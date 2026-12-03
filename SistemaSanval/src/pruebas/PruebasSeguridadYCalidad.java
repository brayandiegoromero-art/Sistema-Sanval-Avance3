package pruebas;

import com.sun.net.httpserver.HttpServer;
import controlador.ApiServidor;
import dao.MensajeContactoDAOImpl;
import dao.ProductoDAOImpl;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import mantenimiento.MantenimientoSistema;
import modelo.Conexion;
import modelo.MensajeContacto;
import modelo.Producto;
import monitoreo.LoggerSanval;
import monitoreo.MonitorSistema;
import util.ValidadorEntrada;

/**
 * Batería automatizada de pruebas de calidad, integridad de inventario,
 * validaciones, manejo seguro de excepciones, prevención de SQL Injection,
 * XSS/Log Injection y verificación CORS/parámetros en el flujo web.
 */
public class PruebasSeguridadYCalidad {

    private static int pruebasEjecutadas = 0;
    private static int pruebasExitosas = 0;
    private static int pruebasFallidas = 0;
    private static int pruebasOmitidasPorBd = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("=================================================================");
        System.out.println("  SUITE DE PRUEBAS DE SOFTWARE Y SEGURIDAD — SISTEMA SANVAL");
        System.out.println("=================================================================");

        Path logTemporal = Files.createTempFile("sanval_test_log_", ".log");
        String propLogPrevia = System.getProperty("sanval.log.file");
        String propDbPrevia = System.getProperty("sanval.db.url");

        System.setProperty("sanval.log.file", logTemporal.toString());
        MonitorSistema.obtenerInstancia().reiniciarContadores();

        try {
            ejecutarSuiteValidaciones();
            ejecutarSuiteIntegridadYExcepcionesSinBD();
            ejecutarSuiteAuditoriaPreparedStatementSQLi();
            ejecutarSuiteFlujoWebYCors();
            ejecutarSuiteMonitoreoYLogger(logTemporal);
            ejecutarSuiteIntegracionRealMySQL();
        } finally {
            restaurarPropiedad("sanval.log.file", propLogPrevia);
            restaurarPropiedad("sanval.db.url", propDbPrevia);
            Files.deleteIfExists(logTemporal);
        }

        System.out.println("-----------------------------------------------------------------");
        System.out.printf("RESUMEN: Ejecutadas=%d | Exitosas=%d | Fallidas=%d | Omitidas(BD offline)=%d%n",
                pruebasEjecutadas, pruebasExitosas, pruebasFallidas, pruebasOmitidasPorBd);
        System.out.println("=================================================================");

        if (pruebasFallidas > 0) {
            System.exit(1);
        }
    }

    private static void ejecutarSuiteValidaciones() {
        System.out.println("\n[SUITE 1] Validaciones de entrada (vacíos, negativos e inválidos)");

        verificar("SKU válido estándar (GOR-01)", ValidadorEntrada.esSkuValido("GOR-01"));
        verificar("SKU válido con guion bajo (TEST_01)", ValidadorEntrada.esSkuValido("TEST_01"));
        verificar("Rechaza SKU nulo", !ValidadorEntrada.esSkuValido(null));
        verificar("Rechaza SKU vacío", !ValidadorEntrada.esSkuValido("   "));
        verificar("Rechaza SKU con espacios o inyección", !ValidadorEntrada.esSkuValido("GOR-01' OR 1=1"));
        verificar("Rechaza SKU demasiado largo (>20)", !ValidadorEntrada.esSkuValido("SKU-DEMASIADO-LARGO-12345"));

        verificar("Acepta stock cero y positivo", ValidadorEntrada.esStockValido(0) && ValidadorEntrada.esStockValido(25));
        verificar("Rechaza stock negativo", !ValidadorEntrada.esStockValido(-1) && !ValidadorEntrada.esStockValido(-999));

        verificar("Acepta cantidad de venta positiva", ValidadorEntrada.esCantidadPositiva(1));
        verificar("Rechaza cantidad cero o negativa", !ValidadorEntrada.esCantidadPositiva(0) && !ValidadorEntrada.esCantidadPositiva(-3));

        verificar("Rechaza precio negativo, NaN e Infinito",
                !ValidadorEntrada.esPrecioValido(-0.01)
                && !ValidadorEntrada.esPrecioValido(Double.NaN)
                && !ValidadorEntrada.esPrecioValido(Double.POSITIVE_INFINITY));
        verificar("Acepta precio válido", ValidadorEntrada.esPrecioValido(45.50));

        verificar("Acepta correo válido", ValidadorEntrada.esCorreoValido("cliente@sanval.com"));
        verificar("Rechaza correos inválidos",
                !ValidadorEntrada.esCorreoValido(null)
                && !ValidadorEntrada.esCorreoValido("correo_sin_arroba")
                && !ValidadorEntrada.esCorreoValido("usuario@dominio")
                && !ValidadorEntrada.esCorreoValido("a b@sanval.com"));

        verificar("Lista blanca de estado de mensajes",
                ValidadorEntrada.esEstadoMensajeValido("Pendiente")
                && ValidadorEntrada.esEstadoMensajeValido("Atendido")
                && !ValidadorEntrada.esEstadoMensajeValido("Eliminado")
                && !ValidadorEntrada.esEstadoMensajeValido(null));

        String xssEscapado = ValidadorEntrada.escaparHtml("<script>alert('xss')</script>");
        verificar("Escape XSS neutraliza etiquetas HTML",
                !xssEscapado.contains("<script>") && xssEscapado.contains("&lt;script&gt;"));

        String logSanitizado = ValidadorEntrada.limpiarParaLog("linea1\r\n2026-12-02 | ERROR | Fake");
        verificar("Sanitización CWE-117 elimina saltos de línea",
                !logSanitizado.contains("\r") && !logSanitizado.contains("\n"));
    }

    private static void ejecutarSuiteIntegridadYExcepcionesSinBD() {
        System.out.println("\n[SUITE 2] Integridad de inventario y manejo seguro de excepciones");

        String propPrevia = System.getProperty("sanval.db.url");
        // Fuerza URL inaccesible para probar resiliencia sin depender de MySQL
        System.setProperty("sanval.db.url", "jdbc:mysql://127.0.0.1:59999/NoExiste?connectTimeout=200&socketTimeout=200");

        try {
            ProductoDAOImpl prodDao = new ProductoDAOImpl();
            MensajeContactoDAOImpl msgDao = new MensajeContactoDAOImpl();

            verificar("ProductoDAO.registrar(null) retorna false sin excepción", !prodDao.registrar(null));
            verificar("ProductoDAO.registrar con stock negativo retorna false",
                    !prodDao.registrar(new Producto("GOR-99", "Prueba", "M", -5)));
            verificar("ProductoDAO.registrar con SKU inválido retorna false",
                    !prodDao.registrar(new Producto("BAD SKU!", "Prueba", "M", 10)));
            verificar("ProductoDAO.reducirStock con cantidad negativa (-5) es bloqueado",
                    !prodDao.reducirStock("GOR-01", -5));
            verificar("ProductoDAO.reducirStock con cantidad 0 es bloqueado",
                    !prodDao.reducirStock("GOR-01", 0));
            verificar("ProductoDAO.actualizarStock con stock negativo es bloqueado",
                    !prodDao.actualizarStock("GOR-01", -1));
            verificar("ProductoDAO.eliminar(null) retorna false sin NPE",
                    !prodDao.eliminar(null));

            verificar("MensajeDAO.guardar(null) retorna false sin NPE", !msgDao.guardar(null));
            verificar("MensajeDAO.guardar con correo inválido retorna false",
                    !msgDao.guardar(new MensajeContacto("Ana", "invalido", "Asunto", "Hola")));
            verificar("MensajeDAO.cambiarEstado con ID<=0 retorna false",
                    !msgDao.cambiarEstado(0, "Atendido"));
            verificar("MensajeDAO.cambiarEstado con estado fuera de lista blanca retorna false",
                    !msgDao.cambiarEstado(1, "Arbitrario"));

            List<Producto> lista = prodDao.listar();
            verificar("ProductoDAO.listar con BD caída retorna lista vacía segura", lista != null && lista.isEmpty());

            List<MensajeContacto> msgs = msgDao.listar();
            verificar("MensajeDAO.listar con BD caída retorna lista vacía segura", msgs != null && msgs.isEmpty());

            MonitorSistema.EstadoSaludBD salud = MonitorSistema.obtenerInstancia().verificarConexionBD();
            verificar("MonitorSistema reporta BD desconectada sin excepción", !salud.isConectada());
            String json = MonitorSistema.obtenerInstancia().obtenerMetricasJson();
            verificar("MonitorSistema.obtenerMetricasJson reporta estado DEGRADED cuando BD falla",
                    json.contains("\"estado\": \"DEGRADED\""));
        } finally {
            restaurarPropiedad("sanval.db.url", propPrevia);
        }
    }

    private static void ejecutarSuiteAuditoriaPreparedStatementSQLi() throws IOException {
        System.out.println("\n[SUITE 3] Verificación estática de PreparedStatement y resistencia a SQL Injection");

        Path raiz = LoggerSanval.resolverDirectorioRaizProyecto();
        Path srcDir = raiz.resolve("SistemaSanval").resolve("src");

        String[] archivosSql = {
            "dao/ProductoDAOImpl.java",
            "dao/MensajeContactoDAOImpl.java",
            "monitoreo/MonitorSistema.java",
            "mantenimiento/MantenimientoSistema.java"
        };

        Pattern patronVariableEnSql = Pattern.compile(
                "(String\\s+sql\\w*\\s*=\\s*\"[^\"]*\"\\s*\\+\\s*(?!\\s*\")|(executeQuery|executeUpdate|prepareStatement)\\s*\\(\\s*\"[^\"]*\"\\s*\\+\\s*(?!\\s*\"))");

        for (String rel : archivosSql) {
            Path archivo = srcDir.resolve(rel);
            verificar("Existe archivo fuente auditado: " + rel, Files.exists(archivo));
            if (Files.exists(archivo)) {
                String codigo = Files.readString(archivo, StandardCharsets.UTF_8);
                boolean usaPreparedStatement = codigo.contains("PreparedStatement")
                        && !codigo.contains("createStatement(");
                if (rel.startsWith("dao/")) {
                    usaPreparedStatement = usaPreparedStatement && codigo.contains("?");
                }
                verificar(rel + " utiliza exclusivamente PreparedStatement (sin Statement crudo)", usaPreparedStatement);

                Matcher m = patronVariableEnSql.matcher(codigo);
                boolean sinConcatenacionDinamica = !m.find();
                verificar(rel + " no concatena variables dentro de sentencias SQL", sinConcatenacionDinamica);
            }
        }

        // Prueba payloads típicos de SQLi contra capa de validación
        String[] payloads = {
            "' OR '1'='1",
            "GOR-01'; DROP TABLE Producto; --",
            "1 UNION SELECT correo, password FROM Usuario --",
            "\" OR \"\"=\""
        };
        ProductoDAOImpl dao = new ProductoDAOImpl();
        for (String payload : payloads) {
            verificar("Payload SQLi rechazado antes de llegar a BD: " + payload,
                    !ValidadorEntrada.esSkuValido(payload) && !dao.reducirStock(payload, 1));
        }
    }

    private static void ejecutarSuiteFlujoWebYCors() throws Exception {
        System.out.println("\n[SUITE 4] Flujo HTTP, CORS, parámetros y contratos en Web_Sanval -> API");

        // Apuntamos temporalmente BD a puerto cerrado para probar validaciones HTTP/CORS de forma aislada
        String propDbPrevia = System.getProperty("sanval.db.url");
        System.setProperty("sanval.db.url", "jdbc:mysql://127.0.0.1:59999/NoExiste?connectTimeout=150&socketTimeout=150");

        HttpServer server = ApiServidor.crearServidor(0);
        server.start();
        int puerto = server.getAddress().getPort();
        String baseUrl = "http://localhost:" + puerto;

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        try {
            // 1. Preflight CORS en /Comprar
            HttpResponse<String> optComprar = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Comprar"))
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("OPTIONS /Comprar responde 204 con cabeceras CORS",
                    optComprar.statusCode() == 204
                    && "*".equals(optComprar.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
                    && optComprar.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains("POST"));

            // 2. Método GET no permitido en /Comprar (evita mutación vía GET)
            HttpResponse<String> getComprar = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Comprar?sku=GOR-01"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("GET /Comprar rechazado con 405 Method Not Allowed", getComprar.statusCode() == 405);

            // 3. POST /Comprar sin query (antes provocaba NullPointerException)
            HttpResponse<String> postSinQuery = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Comprar"))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("POST /Comprar sin parámetros responde 400 SKU_INVALIDO sin caerse",
                    postSinQuery.statusCode() == 400 && postSinQuery.body().contains("SKU_INVALIDO"));

            // 4. POST /Comprar?sku= vacío (antes provocaba ArrayIndexOutOfBoundsException)
            HttpResponse<String> postSkuVacio = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Comprar?sku="))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("POST /Comprar?sku= vacío responde 400 SKU_INVALIDO",
                    postSkuVacio.statusCode() == 400 && postSkuVacio.body().contains("SKU_INVALIDO"));

            // 5. POST /Comprar con intento SQLi
            HttpResponse<String> postSqli = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Comprar?sku='OR'1'='1"))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("POST /Comprar con payload SQLi responde 400 SKU_INVALIDO", postSqli.statusCode() == 400);

            // 6. POST /Comprar con cantidad negativa
            HttpResponse<String> postCantNeg = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Comprar?sku=GOR-01&cantidad=-2"))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("POST /Comprar con cantidad negativa responde 400 CANTIDAD_INVALIDA",
                    postCantNeg.statusCode() == 400 && postCantNeg.body().contains("CANTIDAD_INVALIDA"));

            // 7. Preflight CORS en /Contacto + validación de datos
            HttpResponse<String> optContacto = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Contacto"))
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("OPTIONS /Contacto responde 204 con Allow-Headers: Content-Type",
                    optContacto.statusCode() == 204
                    && optContacto.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("Content-Type"));

            HttpResponse<String> postContactoInvalido = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Contacto"))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString("nombre=Ana&correo=invalido&asunto=Test&mensaje=Hola"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("POST /Contacto con correo inválido responde 400 DATOS_INVALIDOS",
                    postContactoInvalido.statusCode() == 400 && postContactoInvalido.body().contains("DATOS_INVALIDOS"));

            // 8. Endpoint de Salud y Métricas
            HttpResponse<String> getSalud = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Salud")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("GET /Salud responde 200 JSON con métricas y CORS",
                    getSalud.statusCode() == 200
                    && getSalud.headers().firstValue("Content-Type").orElse("").contains("application/json")
                    && "*".equals(getSalud.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
                    && getSalud.body().contains("\"servicio\": \"SistemaSanval-API\"")
                    && getSalud.body().contains("\"totalPeticionesHttp\""));

            // 9. /Mensajes con parámetro ID no numérico
            HttpResponse<String> getMensajesMalId = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/Mensajes?atender=abc"))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("GET /Mensajes?atender=abc maneja parámetro inválido con 200 seguro",
                    getMensajesMalId.statusCode() == 200 && getMensajesMalId.body().contains("SANVAL"));

            // 10. Verificación estática de Web_Sanval
            Path webDir = LoggerSanval.resolverDirectorioRaizProyecto().resolve("Web_Sanval");
            String chatbotJs = Files.readString(webDir.resolve("chatbot.js"), StandardCharsets.UTF_8);
            String contactoHtml = Files.readString(webDir.resolve("contacto.html"), StandardCharsets.UTF_8);

            int ocurrenciasProcesarCompra = contarOcurrencias(chatbotJs, "function procesarCompra(");
            verificar("Web_Sanval/chatbot.js no tiene duplicada procesarCompra()", ocurrenciasProcesarCompra == 1);
            verificar("Web_Sanval/chatbot.js usa encodeURIComponent al llamar /Comprar",
                    chatbotJs.contains("encodeURIComponent(") && chatbotJs.contains("/Comprar?sku="));
            verificar("Web_Sanval/chatbot.js implementa enviarFormularioContacto",
                    chatbotJs.contains("function enviarFormularioContacto(") && chatbotJs.contains("/Contacto"));
            verificar("Web_Sanval/contacto.html conecta el formulario con enviarFormularioContacto",
                    contactoHtml.contains("onsubmit=\"enviarFormularioContacto(event)\""));

        } finally {
            server.stop(0);
            restaurarPropiedad("sanval.db.url", propDbPrevia);
        }
    }

    private static void ejecutarSuiteMonitoreoYLogger(Path logTemporal) throws IOException {
        System.out.println("\n[SUITE 5] Monitoreo estructurado (LoggerSanval y MonitorSistema)");

        MonitorSistema monitor = MonitorSistema.obtenerInstancia();
        long erroresAntes = monitor.getErroresRegistrados();
        long warnsAntes = monitor.getAdvertenciasRegistradas();

        LoggerSanval.info("Pruebas", "Evento informativo de prueba");
        LoggerSanval.warn("Pruebas", "Advertencia de prueba\r\nIntentoSalto");
        LoggerSanval.error("Pruebas", "Error controlado de prueba");

        String contenidoLog = Files.readString(logTemporal, StandardCharsets.UTF_8);
        verificar("LoggerSanval escribe niveles INFO, WARN y ERROR en archivo",
                contenidoLog.contains("| INFO  |")
                && contenidoLog.contains("| WARN  |")
                && contenidoLog.contains("| ERROR |"));
        verificar("LoggerSanval previene líneas falsificadas (CWE-117)",
                contenidoLog.contains("Advertencia de prueba  IntentoSalto"));
        verificar("MonitorSistema contabiliza errores y advertencias",
                monitor.getAdvertenciasRegistradas() > warnsAntes
                && monitor.getErroresRegistrados() > erroresAntes);
        verificar("MonitorSistema calcula tiempo activo válido",
                monitor.getTiempoActivoSegundos() >= 0 && monitor.getTiempoActivoFormateado().matches("\\d{2,}:\\d{2}:\\d{2}"));

        // Verificar resolución por defecto de logs/sanval_sistema.log sin override
        String prev = System.getProperty("sanval.log.file");
        System.clearProperty("sanval.log.file");
        try {
            Path rutaPorDefecto = LoggerSanval.obtenerRutaArchivoLog();
            verificar("Ruta por defecto apunta a logs/sanval_sistema.log",
                    rutaPorDefecto.toString().replace('\\', '/').endsWith("logs/sanval_sistema.log"));
        } finally {
            restaurarPropiedad("sanval.log.file", prev);
        }
    }

    private static void ejecutarSuiteIntegracionRealMySQL() throws Exception {
        System.out.println("\n[SUITE 6] Integración en vivo contra MySQL (SanvalDB)");

        if (!Conexion.verificarConexion()) {
            pruebasOmitidasPorBd++;
            System.out.println("  [SKIP-BD] MySQL (SanvalDB) no es accesible en este entorno; pruebas de BD en vivo omitidas.");
            return;
        }

        String skuPrueba = "SEC-TST-01";
        ProductoDAOImpl dao = new ProductoDAOImpl();
        dao.eliminar(skuPrueba); // limpieza preventiva por si quedó de una ejecución interrumpida

        HttpServer server = ApiServidor.crearServidor(0);
        server.start();
        int puerto = server.getAddress().getPort();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

        try {
            Producto p = new Producto(skuPrueba, "Producto Temporal Seguridad", "M", 2);
            verificar("BD: registrar producto temporal (stock=2)", dao.registrar(p));

            verificar("BD: reducirStock(1) exitoso", dao.reducirStock(skuPrueba, 1));
            verificar("BD: reducirStock(5) rechazado por stock insuficiente (stock=1)",
                    !dao.reducirStock(skuPrueba, 5));

            // Flujo HTTP real /Comprar -> MySQL -> stock=0
            HttpResponse<String> compraOk = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + puerto + "/Comprar?sku=" + skuPrueba))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("Flujo E2E HTTP /Comprar descuenta última unidad (200 OK)", compraOk.statusCode() == 200);

            // Intento de compra con stock=0 debe retornar 409 STOCK_INSUFICIENTE
            HttpResponse<String> compraSinStock = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + puerto + "/Comprar?sku=" + skuPrueba))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            verificar("Flujo E2E HTTP /Comprar bloquea stock negativo (409 STOCK_INSUFICIENTE)",
                    compraSinStock.statusCode() == 409 && compraSinStock.body().contains("STOCK_INSUFICIENTE"));

            verificar("BD: actualizarStock(10) exitoso", dao.actualizarStock(skuPrueba, 10));

            MantenimientoSistema.ResultadoAuditoria aud = MantenimientoSistema.auditarIntegridadInventario();
            verificar("BD: auditoría de integridad confirma BD conectada y 0 stock negativo",
                    aud.isBdDisponible() && aud.getRegistrosStockNegativo() == 0);
        } finally {
            server.stop(0);
            verificar("BD: limpieza de producto temporal exitosa", dao.eliminar(skuPrueba));
        }
    }

    private static void verificar(String nombre, boolean condicion) {
        pruebasEjecutadas++;
        if (condicion) {
            pruebasExitosas++;
            System.out.println("  [PASS] " + nombre);
        } else {
            pruebasFallidas++;
            System.err.println("  [FAIL] " + nombre);
        }
    }

    private static int contarOcurrencias(String texto, String subcadena) {
        int count = 0;
        int idx = 0;
        while ((idx = texto.indexOf(subcadena, idx)) != -1) {
            count++;
            idx += subcadena.length();
        }
        return count;
    }

    private static void restaurarPropiedad(String clave, String valorPrevio) {
        if (valorPrevio == null) {
            System.clearProperty(clave);
        } else {
            System.setProperty(clave, valorPrevio);
        }
    }
}
