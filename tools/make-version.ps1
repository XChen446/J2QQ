# Build-time identity injection.
#
# VERSION at the repo root is the single source of truth for the app version.
# No other file may carry the literal:
#   - META-INF/MANIFEST.MF keeps the @VERSION@ placeholder
#   - bin/MANIFEST.MF (the one `jar cfm` reads) gets it substituted
#   - com.qq.client.BuildInfo is generated for the compile-time identity
#   - tools/make-jad.ps1 reads VERSION directly
#
# Default mode writes the two generated files. -Verify re-reads the built
# artifacts and fails if the jar manifest or the jad disagrees with VERSION.
param(
    [string]$OutDir = "bin",
    [switch]$Verify
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$version = ([System.IO.File]::ReadAllText((Join-Path $root 'VERSION'))).Trim()
if ($version -notmatch '^\d+\.\d+\.\d+$') {
    throw "VERSION must look like MAJOR.MINOR.PATCH, got '$version'"
}

if ($Verify) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $jarPath = (Resolve-Path (Join-Path $OutDir 'J2QQ.jar')).Path
    $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
    try {
        $entry = $zip.GetEntry('META-INF/MANIFEST.MF')
        if (-not $entry) { throw 'jar has no META-INF/MANIFEST.MF' }
        $reader = New-Object System.IO.StreamReader($entry.Open())
        try { $manifest = $reader.ReadToEnd() } finally { $reader.Close() }
    } finally {
        $zip.Dispose()
    }
    $jad = [System.IO.File]::ReadAllText((Resolve-Path (Join-Path $OutDir 'J2QQ.jad')).Path)
    $want = [regex]::Escape($version)
    if ($manifest -notmatch "MIDlet-Version:\s*$want") {
        throw "jar MIDlet-Version does not match VERSION ($version)"
    }
    if ($jad -notmatch "MIDlet-Version:\s*$want") {
        throw "jad MIDlet-Version does not match VERSION ($version)"
    }
    Write-Host "version OK: $version in jar manifest and jad"
    exit 0
}

# 1) BuildInfo.java -- compiled into the jar, never committed
$genDir = Join-Path $OutDir 'gen\com\qq\client'
New-Item -ItemType Directory -Force -Path $genDir | Out-Null
$java = @"
package com.qq.client;

/** Generated from VERSION at build time. Do not edit, do not commit. */
public final class BuildInfo {

    public static final String VERSION = "$version";

    private BuildInfo() {
    }
}
"@
[System.IO.File]::WriteAllText((Join-Path $genDir 'BuildInfo.java'), $java,
    (New-Object System.Text.UTF8Encoding($false)))

# 2) the manifest `jar cfm` will read: substitute the placeholder
$template = [System.IO.File]::ReadAllText((Join-Path $root 'META-INF\MANIFEST.MF'))
if ($template -notmatch '@VERSION@') {
    throw 'META-INF/MANIFEST.MF has no @VERSION@ placeholder'
}
$manifest = $template.Replace('@VERSION@', $version)
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }
[System.IO.File]::WriteAllText((Join-Path $OutDir 'MANIFEST.MF'), $manifest,
    (New-Object System.Text.UTF8Encoding($false)))

Write-Host "version $version -> $OutDir\MANIFEST.MF + $OutDir\gen\com\qq\client\BuildInfo.java"
