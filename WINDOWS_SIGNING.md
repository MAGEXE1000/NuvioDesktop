# Windows Code Signing & SmartScreen Guide

Windows SmartScreen warns users when launching unsigned `.exe` or `.msi` files downloaded from the internet (`"Windows protected your PC"`). Signing `Nuvio.exe`, the shipped native Rust DLLs, and `Nuvio-Installer-<version>-x64.msi` with an Authenticode certificate eliminates the unknown-publisher warning (immediately with an EV / Azure Trusted Signing cert, or once SmartScreen builds reputation on OV certs).

## 1. Local Signing with `publish-release.ps1`

[`scripts/publish-release.ps1`](scripts/publish-release.ps1) automatically locates `signtool.exe` (via `PATH` or `C:\Program Files (x86)\Windows Kits\10\bin\*\x64\signtool.exe`), signs `Nuvio.exe`, custom native DLLs (`player_bridge.dll`, `nuvio_rust_core.dll`, `nuvio_addon_webview.dll`, `nuvio_engine.dll`), and the `.msi` installer with SHA-256 + RFC-3161 timestamping before computing `SHA256SUMS.txt`.

### Using a `.pfx` file

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\publish-release.ps1 `
    -SignPfxPath "C:\certs\nuvio-codesign.pfx" `
    -SignPfxPassword "<your-pfx-password>"
```

### Using a Windows Certificate Store thumbprint (USB token / smartcard / store)

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\publish-release.ps1 `
    -SignCertThumbprint "YOUR_SHA1_CERT_THUMBPRINT"
```

### Using environment variables

Set any combination of:
- `NUVIO_SIGN_PFX_PATH`
- `NUVIO_SIGN_PFX_PASSWORD`
- `NUVIO_SIGN_THUMBPRINT`
- `NUVIO_SIGN_TIMESTAMP_URL` (defaults to `http://timestamp.digicert.com`)

When none of these are set, `publish-release.ps1` prints `CodeSigning: disabled (unsigned)` and packages cleanly without failing.

## 2. Cloud Releases in GitHub Actions

[`.github/workflows/windows-fork-release.yml`](.github/workflows/windows-fork-release.yml) builds native Rust crates, runs `:composeApp:desktopTest`, packages the Portable ZIP and MSI installer, optionally signs outputs, and publishes the GitHub Release.

Add these optional Repository Secrets in GitHub (`Settings -> Secrets and variables -> Actions`):
- `WINDOWS_CERT_PFX_BASE64`: Base64-encoded `.pfx` file (`[Convert]::ToBase64String([IO.File]::ReadAllBytes("cert.pfx"))`)
- `WINDOWS_CERT_PASSWORD`: Password protecting the `.pfx` file

## 3. Free / Low-Cost Options for Open-Source Apps

- **SignPath.io Foundation:** Free automated code signing for eligible open-source GitHub repositories via GitHub Actions integration.
- **Microsoft Azure Trusted Signing:** Cloud-managed code signing that avoids hardware USB tokens and integrates with `TrustedSigning` / `signtool`.
