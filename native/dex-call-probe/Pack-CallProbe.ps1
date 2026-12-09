[CmdletBinding()]
param(
    [switch]$Install,
    [switch]$Run
)

$ErrorActionPreference = 'Stop'

try {
    $ProbeDir = $PSScriptRoot
    $Root = (Get-Item $ProbeDir).Parent.Parent.FullName
    $PayloadDir = Join-Path $ProbeDir "MSIX_CallProbe_Payload"
    $MsixName = "DeX-CallProbe.msix"
    $MsixPath = Join-Path $Root $MsixName

    Write-Host "1. Building dex-call-probe (release)..." -ForegroundColor Cyan
    Push-Location $ProbeDir
    try {
        & cargo build --release
        if ($LASTEXITCODE -ne 0) {
            throw "cargo build failed (exit code $LASTEXITCODE)."
        }
    } finally {
        Pop-Location
    }

    $ProbeExe = Join-Path $ProbeDir "target\release\dex-call-probe.exe"
    if (-not (Test-Path $ProbeExe)) {
        throw "Built binary not found: $ProbeExe"
    }

    Write-Host "2. Staging MSIX payload..." -ForegroundColor Cyan
    if (Test-Path $PayloadDir) {
        Remove-Item -Path $PayloadDir -Recurse -Force
    }
    New-Item -ItemType Directory -Path $PayloadDir | Out-Null
    Copy-Item -Path $ProbeExe -Destination $PayloadDir -Force

    $AssetsSource = Join-Path $Root "composeApp\packaging\windows\Assets"
    $AssetsDest = Join-Path $PayloadDir "Assets"
    Copy-Item -Path $AssetsSource -Destination $AssetsDest -Recurse -Force

    # Full MSIX manifest declaring the exact Bluetooth HFP calling capabilities.
    # NOTE: phoneLineTransportManagement is a restricted capability; sideloading does
    # NOT require Microsoft Store approval, only Partner Center review when publishing.
    $ManifestContent = @"
<?xml version="1.0" encoding="utf-8"?>
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
         xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
         xmlns:uap5="http://schemas.microsoft.com/appx/manifest/uap/windows10/5"
         xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
         IgnorableNamespaces="uap uap5 rescap">
  <Identity Name="CodeDeX.DeXCallProbe" Publisher="CN=CodeDeX" Version="0.1.0.0" ProcessorArchitecture="x64" />
  <Properties>
    <DisplayName>DeX Call HFP Probe</DisplayName>
    <PublisherDisplayName>CodeDeX</PublisherDisplayName>
    <Logo>Assets\StoreLogo.png</Logo>
  </Properties>
  <Dependencies>
    <TargetDeviceFamily Name="Windows.Desktop" MinVersion="10.0.22000.0" MaxVersionTested="10.0.26100.0" />
  </Dependencies>
  <Resources>
    <Resource Language="en-us" />
  </Resources>
  <Applications>
    <Application Id="CallProbe" Executable="dex-call-probe.exe" EntryPoint="Windows.FullTrustApplication">
      <uap:VisualElements DisplayName="DeX Call HFP Probe"
                          Description="Bluetooth HFP PhoneLineTransportDevice go/no-go diagnostic"
                          BackgroundColor="black"
                          Square150x150Logo="Assets\Square150x150Logo.png"
                          Square44x44Logo="Assets\Square44x44Logo.png" />
      <Extensions>
        <uap5:Extension Category="windows.appExecutionAlias" Executable="dex-call-probe.exe" EntryPoint="Windows.FullTrustApplication">
          <uap5:AppExecutionAlias>
            <uap5:ExecutionAlias Alias="dex-call-probe.exe" />
          </uap5:AppExecutionAlias>
        </uap5:Extension>
      </Extensions>
    </Application>
  </Applications>
  <Capabilities>
    <rescap:Capability Name="runFullTrust" />
    <rescap:Capability Name="phoneLineTransportManagement" />
    <uap:Capability Name="phoneCall" />
    <DeviceCapability Name="bluetooth" />
  </Capabilities>
</Package>
"@

    $ManifestPath = Join-Path $PayloadDir "AppxManifest.xml"
    # UTF-8 without BOM is required by makeappx/WinRT manifest parser.
    [System.IO.File]::WriteAllText($ManifestPath, $ManifestContent, (New-Object System.Text.UTF8Encoding $false))

    Write-Host "3. Packing $MsixName..." -ForegroundColor Cyan
    $sdkPaths = @(
        "C:\Program Files (x86)\Windows Kits\10\bin\*\x64\makeappx.exe",
        "C:\Program Files\Windows Kits\10\bin\*\x64\makeappx.exe"
    )
    $makeappx = $null
    foreach ($p in $sdkPaths) {
        $makeappx = (Get-ChildItem $p -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
        if ($makeappx) { break }
    }
    if (-not $makeappx) {
        throw "makeappx.exe not found. Please install the Windows 10/11 SDK."
    }

    & $makeappx pack /d $PayloadDir /p $MsixPath /o
    if ($LASTEXITCODE -ne 0) {
        throw "makeappx pack failed (exit code $LASTEXITCODE)."
    }

    Write-Host "4. Signing $MsixName with DeX developer certificate..." -ForegroundColor Cyan
    & (Join-Path $Root "composeApp\packaging\windows\SignMSIX.ps1") -TargetMsix $MsixName
    if ($LASTEXITCODE -ne 0) {
        throw "SignMSIX.ps1 failed (exit code $LASTEXITCODE)."
    }

    Write-Host "`nBuilt and signed: $MsixPath" -ForegroundColor Green

    if ($Install -or $Run) {
        Write-Host "5. Installing MSIX package..." -ForegroundColor Cyan
        Add-AppxPackage -Path $MsixPath -ForceApplicationShutdown
        Write-Host "Installed CodeDeX.DeXCallProbe." -ForegroundColor Green
    }

    if ($Run) {
        Write-Host "6. Running dex-call-probe.exe (packaged execution alias)..." -ForegroundColor Cyan
        & dex-call-probe.exe --no-pause
    } else {
        Write-Host "`nNext steps on your Windows PC:" -ForegroundColor Yellow
        Write-Host "  1. Pair your Android phone in Windows Bluetooth settings (ensure Calls is enabled)."
        Write-Host "  2. Install: Add-AppxPackage -Path `"$MsixPath`""
        Write-Host "  3. Run    : dex-call-probe.exe"
        Write-Host "     (or 'dex-call-probe.exe --watch' to observe live incoming calls,"
        Write-Host "      and 'dex-call-probe.exe --unregister' afterwards to clean up)"
        Write-Host "  4. Paste the VERDICT block back (also saved to %LOCALAPPDATA%\DeX\logs\call-probe.log)."
    }
}
catch {
    Write-Host "`n[ERROR] Pack-CallProbe.ps1 failed:" -ForegroundColor Red
    Write-Host $_.Exception.Message -ForegroundColor Red
    exit 1
}
