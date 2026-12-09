[CmdletBinding()]
param(
    [string]$CertPath = $env:DEX_SIGN_CER_PATH
)

$ErrorActionPreference = 'Stop'
$HasErrors = $false

$CompromisedThumbprints = @(
    "EBEEE8F4C2AEC05EC1482486BBF7E2B1F53DDC00"
)

if ([string]::IsNullOrWhiteSpace($CertPath) -and -not [string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
    $CertPath = Join-Path $env:LOCALAPPDATA "DeX\signing\DeX-Dev.cer"
}

# Requires Admin privileges to manage LocalMachine certificate stores
if (-Not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "Restarting script with Administrator privileges to install the certificate..." -ForegroundColor Yellow
    $elevArgs = @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$PSCommandPath`"")
    if (-not [string]::IsNullOrWhiteSpace($CertPath)) {
        $elevArgs += @("-CertPath", "`"$CertPath`"")
    }
    $Proc = Start-Process pwsh -ArgumentList $elevArgs -Verb RunAs -PassThru -Wait
    exit $Proc.ExitCode
}

$Root = (Get-Item $PSScriptRoot).Parent.Parent.Parent.FullName
$AppPath = Join-Path $Root "DeX-Compose.msix"

try {
    # Revoke any previously installed compromised public CodeDeX certificate from LocalMachine Root or TrustedPeople
    foreach ($storeName in @("Root", "TrustedPeople")) {
        $revokeStore = New-Object System.Security.Cryptography.X509Certificates.X509Store($storeName, "LocalMachine")
        try {
            $revokeStore.Open("ReadWrite")
            foreach ($badThumb in $CompromisedThumbprints) {
                $badCerts = $revokeStore.Certificates.Find("FindByThumbprint", $badThumb, $false)
                foreach ($badCert in $badCerts) {
                    Write-Host "WARNING: Automatically revoking compromised public CodeDeX certificate ($badThumb) from LocalMachine\$storeName..." -ForegroundColor Yellow
                    $revokeStore.Remove($badCert)
                }
            }
        }
        finally {
            $revokeStore.Close()
        }
    }

    if ([string]::IsNullOrWhiteSpace($CertPath) -or -not (Test-Path $CertPath)) {
        throw "Could not find signing public certificate (.cer) at '$CertPath'. Run SignMSIX.ps1 or pass -CertPath / DEX_SIGN_CER_PATH."
    }

    if (-Not (Test-Path $AppPath)) {
        throw "Could not find DeX-Compose.msix in $Root"
    }

    Write-Host "Checking DeX Signing Certificate..." -ForegroundColor Cyan
    $Cert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($CertPath)
    try {
        $thumb = $Cert.Thumbprint.ToUpperInvariant()
        if ($CompromisedThumbprints -contains $thumb) {
            throw "Refusing to trust compromised public CodeDeX certificate ($thumb)."
        }

        $CertStore = New-Object System.Security.Cryptography.X509Certificates.X509Store("TrustedPeople", "LocalMachine")
        try {
            $CertStore.Open("ReadOnly")
            $Exists = $CertStore.Certificates.Find("FindByThumbprint", $thumb, $false)
        }
        finally {
            $CertStore.Close()
        }

        if ($Exists.Count -gt 0) {
            Write-Host "Certificate already installed in LocalMachine\TrustedPeople." -ForegroundColor Green
        } else {
            Write-Host "Installing Certificate to LocalMachine\TrustedPeople..." -ForegroundColor Cyan
            Import-Certificate -FilePath $CertPath -CertStoreLocation "Cert:\LocalMachine\TrustedPeople" | Out-Null
            Write-Host "Certificate installed successfully." -ForegroundColor Green
        }
    }
    finally {
        $Cert.Dispose()
    }

    Write-Host "Installing/Updating DeX Compose MSIX package..." -ForegroundColor Cyan
    Add-AppxPackage -Path $AppPath -ForceUpdateFromAnyVersion -ForceApplicationShutdown
    Write-Host "DeX Compose installed/updated successfully." -ForegroundColor Green
}
catch {
    $HasErrors = $true
    Write-Host "An error occurred during installation:" -ForegroundColor Red
    Write-Host $_.Exception.Message -ForegroundColor Red
}

if ($HasErrors) {
    Write-Host "`nInstallation completed with errors. Press any key to exit..." -ForegroundColor Yellow
    $null = $Host.UI.RawUI.ReadKey('NoEcho,IncludeKeyDown')
    exit 1
} else {
    Write-Host "`nInstallation completed successfully. Exiting in 3 seconds..." -ForegroundColor Green
    Start-Sleep -Seconds 3
}
