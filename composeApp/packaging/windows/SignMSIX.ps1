[CmdletBinding()]
param(
    [string]$TargetMsix = "DeX.msix",
    [string]$PfxPath = $env:DEX_SIGN_PFX_PATH,
    [string]$PfxPassword = $env:DEX_SIGN_PFX_PASSWORD,
    [string]$CertThumbprint = $env:DEX_SIGN_THUMBPRINT
)

$ErrorActionPreference = 'Stop'

$CompromisedThumbprints = @(
    "EBEEE8F4C2AEC05EC1482486BBF7E2B1F53DDC00"
)

try {
    Write-Host "Starting MSIX Signing Process..." -ForegroundColor Cyan

    $Root = (Get-Item $PSScriptRoot).Parent.Parent.Parent.FullName
    $RootWithSep = $Root.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
    $msixPath = Join-Path $Root $TargetMsix
    if (-not (Test-Path $msixPath)) {
        throw "Target MSIX package not found at: $msixPath"
    }

    # Robustly find signtool.exe
    $sdkPaths = @(
        "C:\Program Files (x86)\Windows Kits\10\bin\*\x64\signtool.exe",
        "C:\Program Files\Windows Kits\10\bin\*\x64\signtool.exe"
    )
    $signtool = $null
    foreach ($path in $sdkPaths) {
        $signtool = (Get-ChildItem $path -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
        if ($signtool) { break }
    }

    if (-not $signtool) {
        throw "signtool.exe not found. Please install the Windows 10/11 SDK."
    }

    Write-Host "Signing MSIX package..." -ForegroundColor Cyan

    if (-not [string]::IsNullOrWhiteSpace($PfxPath)) {
        # Mode A: External PFX outside the repository
        $resolvedPfx = [System.IO.Path]::GetFullPath($PfxPath)
        if ($resolvedPfx.StartsWith($RootWithSep, [System.StringComparison]::OrdinalIgnoreCase)) {
            throw "Refusing to sign with a PFX stored inside the git repository: $resolvedPfx"
        }
        if (-not (Test-Path $resolvedPfx)) {
            throw "Signing PFX file not found: $resolvedPfx"
        }
        if ([string]::IsNullOrWhiteSpace($PfxPassword)) {
            throw "A non-empty PFX password (-PfxPassword or DEX_SIGN_PFX_PASSWORD) is required."
        }
        if ($PfxPassword -eq "1234") {
            throw "Refusing to use insecure hardcoded password '1234' for signing PFX."
        }

        $pfxCert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($resolvedPfx, $PfxPassword)
        try {
            $thumb = $pfxCert.Thumbprint.ToUpperInvariant()
            if ($CompromisedThumbprints -contains $thumb) {
                throw "Refusing to sign with compromised public CodeDeX certificate ($thumb)."
            }
        }
        finally {
            $pfxCert.Dispose()
        }

        & $signtool sign /fd SHA256 /f $resolvedPfx /p $PfxPassword $msixPath
        if ($LASTEXITCODE -ne 0) {
            throw "signtool sign failed (exit code $LASTEXITCODE)."
        }
    }
    elseif (-not [string]::IsNullOrWhiteSpace($CertThumbprint)) {
        # Mode B: Certificate thumbprint in Windows cert store
        $normThumbprint = ($CertThumbprint -replace '[\s:]', '').ToUpperInvariant()
        if ([string]::IsNullOrWhiteSpace($normThumbprint)) {
            throw "Provided -CertThumbprint is empty."
        }
        if ($CompromisedThumbprints -contains $normThumbprint) {
            throw "Refusing to sign with compromised public CodeDeX certificate ($normThumbprint)."
        }

        & $signtool sign /fd SHA256 /sha1 $normThumbprint $msixPath
        if ($LASTEXITCODE -ne 0) {
            throw "signtool sign failed (exit code $LASTEXITCODE)."
        }
    }
    else {
        # Mode C: Local developer signing using Windows CurrentUser\My cert store (no PFX in repo)
        if ([string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
            throw "LOCALAPPDATA is not set; supply -PfxPath/-CertThumbprint or set DEX_SIGN_* env vars."
        }
        $devDir = Join-Path $env:LOCALAPPDATA "DeX\signing"
        if (-not (Test-Path $devDir)) {
            New-Item -ItemType Directory -Path $devDir -Force | Out-Null
        }
        $devCerPath = Join-Path $devDir "DeX-Dev.cer"

        $now = Get-Date
        $cert = Get-ChildItem "Cert:\CurrentUser\My" |
            Where-Object {
                $_.Subject -eq "CN=CodeDeX" -and
                $_.FriendlyName -eq "DeX Local Dev Cert" -and
                $_.HasPrivateKey -and
                $_.NotAfter -gt $now -and
                ($CompromisedThumbprints -notcontains $_.Thumbprint.ToUpperInvariant())
            } |
            Sort-Object NotAfter -Descending |
            Select-Object -First 1

        if (-not $cert) {
            Write-Host "Generating new local DeX developer certificate in CurrentUser\My..." -ForegroundColor Yellow
            $cert = New-SelfSignedCertificate `
                -Type Custom `
                -Subject "CN=CodeDeX" `
                -KeyUsage DigitalSignature `
                -FriendlyName "DeX Local Dev Cert" `
                -CertStoreLocation "Cert:\CurrentUser\My" `
                -TextExtension @("2.5.29.37={text}1.3.6.1.5.5.7.3.3", "2.5.29.19={text}")
            Export-Certificate -Cert $cert -FilePath $devCerPath -Force | Out-Null
            Write-Host "Generated local developer certificate ($($cert.Thumbprint)). Public cert exported to $devCerPath" -ForegroundColor Green
        }
        elseif (-not (Test-Path $devCerPath)) {
            Export-Certificate -Cert $cert -FilePath $devCerPath -Force | Out-Null
        }

        & $signtool sign /fd SHA256 /sha1 $cert.Thumbprint $msixPath
        if ($LASTEXITCODE -ne 0) {
            throw "signtool sign failed (exit code $LASTEXITCODE)."
        }
    }

    # Verify the signature before shipping
    Write-Host "Verifying signature..." -ForegroundColor Cyan
    & $signtool verify /pa $msixPath
    if ($LASTEXITCODE -ne 0) {
        throw "Signature verification FAILED - do not distribute this MSIX."
    }

    Write-Host "Signature verified OK. Ready for distribution." -ForegroundColor Green
}
catch {
    Write-Host "`n[ERROR] SignMSIX.ps1 failed:" -ForegroundColor Red
    Write-Host $_.Exception.Message -ForegroundColor Red
    exit 1
}
