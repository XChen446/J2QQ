#requires -Version 7.0
<#
  Append MIDP 2.0 signature attributes to a JAD file.

  The JAD gets two kinds of attributes (JSR 118 / Java ME JadTool semantics):

    MIDlet-Certificate-1-n   base64 DER of the signer chain, LEAF FIRST.
                             The root MUST be omitted: the device is supposed to
                             already have it in its trust store.
    MIDlet-Jar-RSA-SHA1      base64 PKCS#1 v1.5 signature with SHA-1 over the
                             raw bytes of the JAR file.

  MIDlet-Jar-Size must already match the final JAR, so run tools/make-jad.ps1
  AFTER signing the jar and BEFORE calling this script.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Jar,
    [Parameter(Mandatory)][string]$Jad,
    [Parameter(Mandatory)][string]$Keystore,
    [Parameter(Mandatory)][string]$StorePass
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Security.Cryptography.X509Certificates

foreach ($p in @($Jar, $Jad, $Keystore)) {
    if (-not (Test-Path -LiteralPath $p)) { throw "not found: $p" }
}

$Jar = (Resolve-Path -LiteralPath $Jar).Path
$Jad = (Resolve-Path -LiteralPath $Jad).Path

# --------------------------------------------------------------------------
# 1. load the signing chain
# --------------------------------------------------------------------------
$chain = [System.Security.Cryptography.X509Certificates.X509Certificate2Collection]::new()
$chain.Import($Keystore, $StorePass,
    [System.Security.Cryptography.X509Certificates.X509KeyStorageFlags]::Exportable)

$leaf = $chain | Where-Object { $_.HasPrivateKey } | Select-Object -First 1
if (-not $leaf) { throw 'no private-key entry in the signing keystore' }

# Walk leaf -> issuer -> ... and stop before the self-signed root.
$ordered = @($leaf)
$seen = @{ $leaf.Thumbprint = $true }
$current = $leaf
for ($i = 0; $i -lt 8; $i++) {
    $next = $chain | Where-Object {
        $_.Subject -eq $current.Issuer -and -not $seen.ContainsKey($_.Thumbprint)
    } | Select-Object -First 1
    if (-not $next) { break }
    # a self-signed cert is its own issuer; that is the root and it stays out
    if ($next.Subject -eq $next.Issuer) {
        Write-Host "root excluded from jad: $($next.Subject)"
        break
    }
    $ordered += $next
    $seen[$next.Thumbprint] = $true
    $current = $next
}

Write-Host "signer        : $($leaf.Subject)"
Write-Host "chain in jad  : $($ordered.Count) certificate(s), leaf first"
$ordered | ForEach-Object { Write-Host "  - $($_.Subject)" }

# --------------------------------------------------------------------------
# 2. sign the jar bytes with SHA1withRSA
# --------------------------------------------------------------------------
$jarBytes = [System.IO.File]::ReadAllBytes($Jar)
# GetRSAPrivateKey is a C# extension method; PowerShell cannot dispatch those,
# so reach it through the declaring type.
$rsaExt = 'System.Security.Cryptography.X509Certificates.RSACertificateExtensions' -as [type]
$rsa = $rsaExt::GetRSAPrivateKey($leaf)
if (-not $rsa) { throw 'signing certificate has no usable RSA private key' }
try {
    $sig = $rsa.SignData($jarBytes,
        [System.Security.Cryptography.HashAlgorithmName]::SHA1,
        [System.Security.Cryptography.RSASignaturePadding]::Pkcs1)
} finally {
    $rsa.Dispose()
}
Write-Host "jar bytes     : $($jarBytes.Length), signature $($sig.Length) bytes"

# --------------------------------------------------------------------------
# 3. rewrite the jad
# --------------------------------------------------------------------------
$attrs = [System.Collections.Generic.List[string]]::new()
for ($n = 1; $n -le $ordered.Count; $n++) {
    $attrs.Add("MIDlet-Certificate-1-$n" + ': ' + [Convert]::ToBase64String($ordered[$n - 1].RawData))
}
$attrs.Add('MIDlet-Jar-RSA-SHA1' + ': ' + [Convert]::ToBase64String($sig))

# drop any previous signature block first so re-runs are idempotent
$text = [System.IO.File]::ReadAllText($Jad)
$kept = ($text -split "`r?`n" | Where-Object {
    $_ -notmatch '^MIDlet-Certificate-\d+-\d+\s*:' -and
    $_ -notmatch '^MIDlet-Jar-RSA-SHA1(-\d+)?\s*:'
}) -join "`r`n"

# No BOM: some handsets reject a jad that starts with one.
[System.IO.File]::WriteAllText(
    $Jad,
    $kept.TrimEnd() + "`r`n" + ($attrs -join "`r`n") + "`r`n",
    [System.Text.UTF8Encoding]::new($false))

Write-Host "jad updated   : $Jad"
Write-Host 'done.'
