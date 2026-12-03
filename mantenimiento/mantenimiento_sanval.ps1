<#
.SYNOPSIS
    Script de mantenimiento operativo: rotación/limpieza de logs y auditoría de inventario.
.DESCRIPTION
    1. Rota logs\sanval_sistema.log cuando supera MaxLogSizeMB (o con -ForceRotate),
       comprimiéndolo en logs\archive\ en formato .zip/.gz.
    2. Elimina logs archivados con más de RetentionDays días.
    3. Si el backend Java está compilado y -SkipInventoryCheck no está activo, ejecuta
       mantenimiento.MantenimientoSistema --auditar-inventario.
#>
[CmdletBinding()]
param(
    [int]$MaxLogSizeMB = 5,
    [int]$RetentionDays = 30,
    [switch]$ForceRotate,
    [switch]$SkipInventoryCheck
)

$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$LogDir = Join-Path $ProjectRoot "logs"
$LogFile = Join-Path $LogDir "sanval_sistema.log"
$ArchiveDir = Join-Path $LogDir "archive"

function Write-MantLog {
    param([string]$Nivel, [string]$Mensaje)
    if (-not (Test-Path -LiteralPath $LogDir)) {
        New-Item -ItemType Directory -Path $LogDir -Force | Out-Null
    }
    $Fecha = Get-Date -Format "yyyy-MM-dd HH:mm:ss.fff"
    $Linea = "{0} | {1,-5} | {2,-22} | {3}" -f $Fecha, $Nivel, "MantenimientoPS", $Mensaje
    Add-Content -LiteralPath $LogFile -Value $Linea -Encoding UTF8
    Write-Output $Linea
}

if (-not (Test-Path -LiteralPath $LogDir)) {
    New-Item -ItemType Directory -Path $LogDir -Force | Out-Null
}
if (-not (Test-Path -LiteralPath $ArchiveDir)) {
    New-Item -ItemType Directory -Path $ArchiveDir -Force | Out-Null
}

$MaxBytes = [int64]$MaxLogSizeMB * 1MB

if (Test-Path -LiteralPath $LogFile) {
    $ItemLog = Get-Item -LiteralPath $LogFile
    if ($ForceRotate -or $ItemLog.Length -ge $MaxBytes) {
        $Stamp = Get-Date -Format "yyyyMMdd_HHmmss"
        $ArchivoTemp = Join-Path $ArchiveDir "sanval_sistema_$Stamp.log"
        $ArchivoZip = Join-Path $ArchiveDir "sanval_sistema_$Stamp.log.zip"

        Copy-Item -LiteralPath $LogFile -Destination $ArchivoTemp -Force
        Compress-Archive -LiteralPath $ArchivoTemp -DestinationPath $ArchivoZip -Force
        Remove-Item -LiteralPath $ArchivoTemp -Force
        Clear-Content -LiteralPath $LogFile -Encoding UTF8

        Write-MantLog -Nivel "INFO" -Mensaje "Log rotado y comprimido en $($ArchivoZip | Split-Path -Leaf) (tamaño previo=$($ItemLog.Length) bytes)."
    } else {
        Write-MantLog -Nivel "INFO" -Mensaje "Rotación omitida: tamaño actual ($($ItemLog.Length) bytes) menor a $MaxLogSizeMB MB."
    }
} else {
    New-Item -ItemType File -Path $LogFile -Force | Out-Null
    Write-MantLog -Nivel "INFO" -Mensaje "Archivo sanval_sistema.log inicializado por mantenimiento."
}

# Limpieza de logs históricos vencidos
$FechaLimite = (Get-Date).AddDays(-$RetentionDays)
$Archivados = Get-ChildItem -LiteralPath $ArchiveDir -Filter "sanval_sistema_*" |
              Where-Object { $_.LastWriteTime -lt $FechaLimite }

$Eliminados = 0
foreach ($a in $Archivados) {
    Remove-Item -LiteralPath $a.FullName -Force
    $Eliminados++
}
Write-MantLog -Nivel "INFO" -Mensaje "Limpieza de archivos de log (> $RetentionDays días): $Eliminados archivo(s) eliminado(s)."

# Auditoría opcional de integridad de inventario usando la clase Java si está compilada
if (-not $SkipInventoryCheck) {
    $TargetClasses = Join-Path $ProjectRoot "SistemaSanval\target\classes"
    $AntClasses = Join-Path $ProjectRoot "SistemaSanval\build\classes"
    $ClassesPath = if (Test-Path -LiteralPath $TargetClasses) { $TargetClasses } elseif (Test-Path -LiteralPath $AntClasses) { $AntClasses } else { $null }

    $JdbcJar = Join-Path $ProjectRoot "mysql-connector-j-26.10.0\mysql-connector-j-26.10.0\mysql-connector-j-26.10.0.jar"
    $JavaExe = if (Test-Path "C:\Program Files\Java\jdk-25.0.3\bin\java.exe") { "C:\Program Files\Java\jdk-25.0.3\bin\java.exe" } else { "java" }

    if ($ClassesPath -and (Test-Path -LiteralPath $JdbcJar)) {
        Write-Output "Ejecutando auditoría de integridad de inventario en SanvalDB..."
        & $JavaExe -cp "$ClassesPath;$JdbcJar" mantenimiento.MantenimientoSistema --auditar-inventario
    } else {
        Write-MantLog -Nivel "WARN" -Mensaje "Auditoría de inventario Java omitida (compilar SistemaSanval primero)."
    }
}

exit 0
