# Guía de Despliegue — Sistema Sanval (`I58N-PROY-2026A`)

Esta guía describe el procedimiento completo para inicializar la base de datos **SanvalDB**, compilar y ejecutar el backend Java en el puerto **8080** mediante **Maven** (manteniendo compatibilidad con NetBeans Ant) y servir el frontend web **`Web_Sanval`**.

---

## 1. Arquitectura y Requisitos Previos

| Componente | Tecnología | Puerto / Ruta |
| :--- | :--- | :--- |
| Base de datos | MySQL Server 8.0 | `localhost:3306` (`SanvalDB`) |
| Backend / API HTTP | Java 25 (`ApiServidor.java`) + Maven | `http://localhost:8080` |
| Panel Administrativo | Java Swing (`FrmAdministrador.java`) | Aplicación de escritorio |
| Frontend Web | HTML5 / CSS3 / JS (`Web_Sanval/`) | `http://localhost:5500` (servidor estático) |

### Software requerido
- **JDK 25** (instalado en `C:\Program Files\Java\jdk-25.0.3` o equivalente en `JAVA_HOME`).
- **Apache Maven 3.9+** (incluido también en NetBeans: `C:\Program Files\NetBeans-25\netbeans\java\maven\bin\mvn.cmd`).
- **MySQL Server 8.0** (con `mysql` y `mysqldump` disponibles).
- **Python 3** o extensión **Live Server** (VS Code) para servir los archivos estáticos de `Web_Sanval`.

---

## 2. Paso 1: Levantar MySQL y cargar `SanvalDB.sql`

1. Verifica que el servicio de **MySQL80** esté iniciado en Windows (`services.msc` o PowerShell como administrador):
   ```powershell
   Start-Service MySQL80
   ```
2. Ejecuta el script `SanvalDB.sql` ubicado en la raíz del proyecto para crear la base de datos, tablas y los 12 productos iniciales:
   ```powershell
   & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p < "SanvalDB.sql"
   ```
   *(También puedes abrir `SanvalDB.sql` en **MySQL Workbench** y ejecutarlo completo).*
3. **Configuración de credenciales (opcional):**
   Por defecto, `Conexion.java` se conecta a `jdbc:mysql://localhost:3306/SanvalDB?useSSL=false&serverTimezone=UTC` con usuario `root` y contraseña `root`.
   Si tu entorno usa credenciales distintas, puedes sobrescribirlas mediante variables de entorno o propiedades JVM sin recompilar el código:
   ```powershell
   $env:SANVAL_DB_URL = "jdbc:mysql://localhost:3306/SanvalDB?useSSL=false&serverTimezone=UTC"
   $env:SANVAL_DB_USER = "root"
   $env:SANVAL_DB_PASSWORD = "tu_password"
   ```

---

## 3. Paso 2: Compilar y ejecutar el Backend Java con Maven (Puerto 8080)

Ubícate dentro de la carpeta del proyecto Java `SistemaSanval`:

```powershell
cd "C:\Users\braya\OneDrive\Documentos\Sistema-Sanval-Avance3 2.0\Sistema-Sanval-Avance3\SistemaSanval"
```

### 3.1 Compilar y empaquetar
```powershell
mvn clean package
```
Este comando:
- Compila las fuentes en `src/` preservando la estructura original (`controlador`, `dao`, `modelo`, `vista`, `monitoreo`, `mantenimiento`, `util`, `pruebas`).
- Descarga/resuelve la dependencia `com.mysql:mysql-connector-j:26.10.0`.
- Genera el artefacto `target/SistemaSanval-1.0.0.jar` y copia sus librerías en `target/lib/`.

> **Nota para entornos sin acceso a Internet:** si ya cuentas con `mysql-connector-j-26.10.0.jar` en la carpeta del proyecto, puedes instalarlo en el repositorio local de Maven con:
> ```powershell
> mvn install:install-file -Dfile="..\mysql-connector-j-26.10.0\mysql-connector-j-26.10.0\mysql-connector-j-26.10.0.jar" -DgroupId=com.mysql -DartifactId=mysql-connector-j -Dversion=26.10.0 -Dpackaging=jar
> ```

### 3.2 Iniciar la API HTTP en el puerto 8080
Opción A — Con Maven (`exec-maven-plugin`):
```powershell
mvn exec:java
```
Opción B — Con el JAR empaquetado:
```powershell
java -jar target\SistemaSanval-1.0.0.jar
```
Opción C — Desde NetBeans (proyecto Ant original intacto):
- Abrir la carpeta `SistemaSanval` en NetBeans y ejecutar **Run Project** (`controlador.ApiServidor`).

### 3.3 Endpoints disponibles en el puerto 8080
- `POST http://localhost:8080/Comprar?sku=GOR-01` — Descuenta stock en MySQL.
- `POST http://localhost:8080/Contacto` — Registra mensajes de clientes en `MensajeContacto`.
- `GET http://localhost:8080/Mensajes` — Panel web interno para revisar y atender mensajes.
- `GET http://localhost:8080/Salud` y `GET http://localhost:8080/Metricas` — Métricas JSON de salud y rendimiento.

### 3.4 Iniciar el Panel Administrativo de Inventario (opcional en paralelo)
```powershell
mvn exec:java "-Dexec.mainClass=vista.FrmAdministrador"
```

---

## 4. Paso 3: Servir los archivos de `Web_Sanval`

Para evitar restricciones de navegador con `file://` y validar correctamente el flujo CORS hacia `http://localhost:8080`, sirve `Web_Sanval` mediante un servidor HTTP local.

### Opción A — Servidor HTTP con Python (recomendado y rápido)
En otra terminal, ubícate en `Web_Sanval` y ejecuta:
```powershell
cd "C:\Users\braya\OneDrive\Documentos\Sistema-Sanval-Avance3 2.0\Sistema-Sanval-Avance3\Web_Sanval"
python -m http.server 5500
```
Luego abre en el navegador:
- Inicio: `http://localhost:5500/inicio.html`
- Catálogo: `http://localhost:5500/catalogo.html`
- Nosotros: `http://localhost:5500/nosotros.html`
- Contacto: `http://localhost:5500/contacto.html`

### Opción B — VS Code Live Server
1. Abre la carpeta `Web_Sanval` en VS Code.
2. Haz clic derecho sobre `inicio.html` y selecciona **Open with Live Server** (puerto `5500`).

---

## 5. Verificación Post-Despliegue

1. **Salud del backend y base de datos:** consulta `http://localhost:8080/Salud` y confirma `"estado": "UP"` y `"conectada": true`.
2. **Prueba de compra web -> BD:** en `catalogo.html`, pulsa **"Añadir al Carrito"** en un producto (ej. `GOR-01`) y verifica la alerta de confirmación y el registro `[INFO]` en `logs/sanval_sistema.log`.
3. **Prueba de contacto web -> BD:** envía un mensaje desde `contacto.html` y compruébalo en `http://localhost:8080/Mensajes`.
4. **Prueba de suite automatizada:**
   ```powershell
   mvn exec:java "-Dexec.mainClass=pruebas.PruebasSeguridadYCalidad"
   ```
