<#
.SYNOPSIS
    Script de respaldo automático de la base de datos SanvalDB con mysqldump y limpieza de respaldos antiguos.
.DESCRIPTION
    Genera un respaldo SQL con marca de fecha/hora en mantenimiento\backups\,
    registra el resultado en logs\sanval_sistema.log y elimina respaldos con más de N días.
#>
[CmdletBinding()]
param(
    [string]$DbHost = $(if ($env:SANVAL_DB_HOST) { $env:SANVAL_DB_HOST } else { "localhost" }),
    [int]$DbPort = $(if ($env:SANVAL_DB_PORT) { [int]$env:SANVAL_DB_PORT } else { 3306 }),
    [string]$DbName = $(if ($env:SANVAL_DB_NAME) { $env:SANVAL_DB_NAME } else { "SanvalDB" }),
    [string]$DbUser = $(if ($env:SANVAL_DB_USER) { $env:SANVAL_DB_USER } else { "root" }),
    [string]$DbPassword = $(if ($env:SANVAL_DB_PASSWORD) { $env:SANVAL_DB_PASSWORD } else { "root" }),
    [int]$RetentionDays = 7,
    [string]$BackupDir = (Join-Path $PSScriptRoot "backups")
)

$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$LogDir = Join-Path $ProjectRoot "logs"
$LogFile = Join-Path $LogDir "sanval_sistema.log"

function Write-SanvalLog {
    param(
        [ValidateSet("INFO", "WARN", "ERROR")]
        [string]$Nivel,
        [string]$Mensaje
    )
    if (-not (Test-Path -LiteralPath $LogDir)) {
        New-Item -ItemType Directory -Path $LogDir -Force | Out-Null
    }
    $Fecha = Get-Date -Format "yyyy-MM-dd HH:mm:ss.fff"
    $Linea = "{0} | {1,-5} | {2,-22} | {3}" -f $Fecha, $Nivel, "BackupSanval", $Mensaje
    Add-Content -LiteralPath $LogFile -Value $Linea -Encoding UTF8
    if ($Nivel -eq "ERROR") {
        Write-Error $Linea -ErrorAction Continue
    } else {
        Write-Output $Linea
    }
}

function Resolve-MysqldumpPath {
    $cmd = Get-Command mysqldump -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }
    $candidatos = @(
        "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqldump.exe",
        "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysqldump.exe",
        "C:\xampp\mysql\bin\mysqldump.exe"
    )
    foreach ($ruta in $candidatos) {
        if (Test-Path -LiteralPath $ruta) {
            return $ruta
        }
    }
    return $null
}

$MysqldumpExe = Resolve-MysqldumpPath
if (-not $MysqldumpExe) {
    Write-SanvalLog -Nivel "ERROR" -Mensaje "No se encontró mysqldump.exe en PATH ni en rutas estándar de MySQL."
    exit 1
}

if (-not (Test-Path -LiteralPath $BackupDir)) {
    New-Item -ItemType Directory -Path $BackupDir -Force | Out-Null
}

$Timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$ArchivoBackup = Join-Path $BackupDir ("{0}_{1}.sql" -f $DbName, $Timestamp)

$PrevPwd = $env:MYSQL_PWD
try {
    if ($DbPassword) {
        $env:MYSQL_PWD = $DbPassword
    }

    Write-SanvalLog -Nivel "INFO" -Mensaje "Iniciando respaldo de $DbName en $ArchivoBackup"

    $Argumentos = @(
        "--host=$DbHost",
        "--port=$DbPort",
        "--user=$DbUser",
        "--single-transaction",
        "--routines",
        "--triggers",
        "--events",
        "--databases", $DbName,
        "--result-file=$ArchivoBackup"
    )

    $Proceso = Start-Process -FilePath $MysqldumpExe -ArgumentList $Argumentos -NoNewWindow -Wait -PassThru
    if ($Proceso.ExitCode -ne 0) {
        if (Test-Path -LiteralPath $ArchivoBackup) {
            Remove-Item -LiteralPath $ArchivoBackup -Force -ErrorAction SilentlyContinue
        }
        Write-SanvalLog -Nivel "ERROR" -Mensaje "mysqldump finalizó con código de salida $($Proceso.ExitCode)."
        exit 1
    }

    $InfoArchivo = Get-Item -LiteralPath $ArchivoBackup
    if ($InfoArchivo.Length -le 0) {
        Remove-Item -LiteralPath $ArchivoBackup -Force -ErrorAction SilentlyContinue
        Write-SanvalLog -Nivel "ERROR" -Mensaje "El archivo de respaldo generado está vacío y fue descartado."
        exit 1
    }

    $TamanoKB = [Math]::Round($InfoArchivo.Length / 1KB, 2)
    Write-SanvalLog -Nivel "INFO" -Mensaje "Respaldo completado exitosamente: $($InfoArchivo.Name) ($TamanoKB KB)"

    # Limpieza de respaldos antiguos según política de retención
    $FechaLimite = (Get-Date).AddDays(-$RetentionDays)
    $Antiguos = Get-ChildItem -LiteralPath $BackupDir -Filter "${DbName}_*.sql" |
                Where-Object { $_.LastWriteTime -lt $FechaLimite }

    $Eliminados = 0
    foreach ($archivo in $Antiguos) {
        Remove-Item -LiteralPath $archivo.FullName -Force
        $Eliminados++
    }
    Write-SanvalLog -Nivel "INFO" -Mensaje "Limpieza de retención (> $RetentionDays días): $Eliminados respaldo(s) antiguo(s) eliminado(s)."
    exit 0
}
catch {
    if (Test-Path -LiteralPath $ArchivoBackup) {
        Remove-Item -LiteralPath $ArchivoBackup -Force -ErrorAction SilentlyContinue
    }
    Write-SanvalLog -Nivel "ERROR" -Mensaje "Excepción durante el respaldo: $($_.Exception.Message)"
    exit 1
}
finally {
    if ($null -eq $PrevPwd) {
        Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    } else {
        $env:MYSQL_PWD = $PrevPwd
    }
}
