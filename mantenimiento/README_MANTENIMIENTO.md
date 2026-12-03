# Guía de Mantenimiento, Respaldos y Automatización — Sistema Sanval

Esta carpeta contiene las herramientas operativas para garantizar la continuidad de la base de datos **`SanvalDB`**, la rotación controlada de **`logs/sanval_sistema.log`** y la auditoría periódica de integridad del inventario.

---

## 1. Inventario de Herramientas de Mantenimiento

| Archivo | Función |
| :--- | :--- |
| `mantenimiento/backup_sanval.ps1` | Respaldo automático de `SanvalDB` vía `mysqldump` con marca de fecha/hora y limpieza de respaldos antiguos. |
| `mantenimiento/backup_sanval.bat` | Envoltorio CMD para ejecutar `backup_sanval.ps1` desde el Programador de Tareas o doble clic. |
| `mantenimiento/mantenimiento_sanval.ps1` | Rotación/compresión de logs históricos y disparo de la auditoría de inventario. |
| `SistemaSanval/src/mantenimiento/MantenimientoSistema.java` | Clase Java para rotación GZIP de logs y auditoría SQL de integridad de inventario. |

---

## 2. Procedimiento de Respaldo (Backup de `SanvalDB`)

### 2.1 Ejecución manual
Desde PowerShell (ubicado en la raíz del proyecto):
```powershell
powershell -ExecutionPolicy Bypass -File .\mantenimiento\backup_sanval.ps1
```
O especificando parámetros personalizados (credenciales, retención):
```powershell
powershell -ExecutionPolicy Bypass -File .\mantenimiento\backup_sanval.ps1 -DbUser "root" -DbPassword "root" -RetentionDays 14
```
También se puede ejecutar mediante el archivo batch:
```cmd
mantenimiento\backup_sanval.bat
```

### 2.2 Resultado esperado
- Se genera un archivo SQL consistente (`--single-transaction --routines --triggers --events`) en:
  `mantenimiento\backups\SanvalDB_YYYYMMDD_HHmmss.sql`
- Se verifica que el código de salida de `mysqldump` sea `0` y el archivo no esté vacío.
- Se eliminan automáticamente los respaldos con antigüedad mayor a **7 días** (`-RetentionDays 7`).
- Se registra el resultado en `logs\sanval_sistema.log`.

---

## 3. Procedimiento de Restauración (Recovery)

En caso de pérdida de datos o corrupción de tablas:

1. **Detener el servidor API (`ApiServidor`)** para evitar escrituras concurrentes durante la restauración.
2. **Identificar el archivo de respaldo** más reciente en `mantenimiento\backups\` (ej. `SanvalDB_20261202_230000.sql`).
3. **Restaurar usando `mysql.exe`** en PowerShell:
   ```powershell
   Get-Content -Raw ".\mantenimiento\backups\SanvalDB_20261202_230000.sql" | & "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p
   ```
   *(En CMD clásico también funciona: `mysql -u root -p < mantenimiento\backups\SanvalDB_20261202_230000.sql`).*
4. **Verificar integridad post-restauración:**
   ```powershell
   cd SistemaSanval
   mvn exec:java "-Dexec.mainClass=mantenimiento.MantenimientoSistema" "-Dexec.args=--auditar-inventario"
   ```
5. **Reiniciar `ApiServidor`** y validar `http://localhost:8080/Salud`.

---

## 4. Rotación de Logs e Integridad de Inventario

### 4.1 Con PowerShell
```powershell
# Rotar solo si supera 5 MB y limpiar archivos con más de 30 días
powershell -ExecutionPolicy Bypass -File .\mantenimiento\mantenimiento_sanval.ps1

# Forzar rotación inmediata
powershell -ExecutionPolicy Bypass -File .\mantenimiento\mantenimiento_sanval.ps1 -ForceRotate
```

### 4.2 Con Java / Maven (`MantenimientoSistema.java`)
```powershell
cd SistemaSanval
mvn exec:java "-Dexec.mainClass=mantenimiento.MantenimientoSistema" "-Dexec.args=--rotar-logs --auditar-inventario"
```
La auditoría revisa en `SanvalDB`:
- Productos sin registro en la tabla `Inventario`.
- Registros con stock negativo (`cantidadActual < 0`).
- Productos en stock crítico (`cantidadActual <= 10`).
- Precios inválidos (`precioUnitario <= 0`).

---

## 5. Programación Automática de Tareas

### 5.1 Windows — Programador de Tareas (`Task Scheduler`)

#### Opción A — Línea de comandos (`schtasks`)
Ejecuta en PowerShell o CMD como Administrador para programar el **respaldo diario a las 02:00 AM**:
```cmd
schtasks /Create /TN "Sanval_Backup_Diario" /TR "\"C:\Users\braya\OneDrive\Documentos\Sistema-Sanval-Avance3 2.0\Sistema-Sanval-Avance3\mantenimiento\backup_sanval.bat\"" /SC DAILY /ST 02:00 /F
```
Y para programar el **mantenimiento semanal de logs e inventario (domingos 03:00 AM)**:
```cmd
schtasks /Create /TN "Sanval_Mantenimiento_Semanal" /TR "powershell.exe -NoProfile -ExecutionPolicy Bypass -File \"C:\Users\braya\OneDrive\Documentos\Sistema-Sanval-Avance3 2.0\Sistema-Sanval-Avance3\mantenimiento\mantenimiento_sanval.ps1\"" /SC WEEKLY /D SUN /ST 03:00 /F
```

#### Opción B — Interfaz gráfica (`taskschd.msc`)
1. Presiona `Win + R`, escribe `taskschd.msc` y pulsa Enter.
2. Haz clic en **Crear tarea básica...**.
3. Nombre: `Sanval_Backup_Diario`.
4. Desencadenador: **Diariamente** a las `02:00:00`.
5. Acción: **Iniciar un programa**:
   - Programa o script: `powershell.exe`
   - Argumentos: `-NoProfile -ExecutionPolicy Bypass -File "C:\Users\braya\OneDrive\Documentos\Sistema-Sanval-Avance3 2.0\Sistema-Sanval-Avance3\mantenimiento\backup_sanval.ps1"`
6. Finaliza y ejecuta una prueba manual con **Ejecutar**.

---

### 5.2 Linux / macOS — `cron`
Si el backend y MySQL se despliegan en un servidor Linux, edita la tabla cron con `crontab -e`:

```cron
# Respaldo diario de SanvalDB a las 02:00 AM (retención de 7 días)
0 2 * * * MYSQL_PWD="root" mysqldump -h localhost -u root --single-transaction --routines --triggers --databases SanvalDB > /opt/sanval/mantenimiento/backups/SanvalDB_$(date +\%Y\%m\%d_\%H\%M\%S).sql && find /opt/sanval/mantenimiento/backups -name "SanvalDB_*.sql" -mtime +7 -delete

# Rotación de logs y auditoría de inventario todos los domingos a las 03:00 AM
0 3 * * 0 java -cp "/opt/sanval/SistemaSanval/target/SistemaSanval-1.0.0.jar:/opt/sanval/SistemaSanval/target/lib/*" mantenimiento.MantenimientoSistema --rotar-logs --auditar-inventario >> /opt/sanval/logs/sanval_sistema.log 2>&1
```
