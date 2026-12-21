# Generate J2QQ.jad.
#
# Why a script instead of batch echo: the jad carries a long attribute with a
# backslash continuation plus a value backfilled from the jar size, and batch
# quoting/continuation rules are unreliable for both.
param(
    [Parameter(Mandatory=$true)][string]$Jar,
    [Parameter(Mandatory=$true)][string]$Jad,
    [string]$Version = "2.0.0"
)

$ErrorActionPreference = 'Stop'
$size = (Get-Item -LiteralPath $Jar).Length

# MIDlet-Permissions is new in this rewrite. The old jad had none at all, so on
# a real handset socket / RMS would either prompt forever or be refused:
#   Connector.socket -> the WebSocket to the OneBot backend
#   Connector.http   -> avatar and chat image downloads
#   rms              -> cached friends / groups / self info
#   Connector.file   -> JSR-75 save to phone / media picker
#   RecordControl    -> JSR-135 microphone recording for voice messages
#   VideoControl.getSnapshot -> JSR-135 camera snapshot for the 拍摄 button
$lines = @(
    "MIDlet-1: J2QQ, /icon.png, com.qq.client.QQMidlet"
    "MIDlet-Jar-Size: $size"
    "MIDlet-Jar-URL: $(Split-Path -Leaf $Jar)"
    "MIDlet-Name: J2QQ"
    "MIDlet-Vendor: J2ME-Demo"
    "MIDlet-Version: $Version"
    "MicroEdition-Configuration: CLDC-1.1"
    "MicroEdition-Profile: MIDP-2.0"
    "MIDlet-Permissions: javax.microedition.io.Connector.socket,\"
    " javax.microedition.io.Connector.http, javax.microedition.rms,\"
    " javax.microedition.io.Connector.file,\"
    " javax.microedition.media.control.RecordControl,\"
    " javax.microedition.media.control.VideoControl.getSnapshot"
)

$full = [System.IO.Path]::GetFullPath($Jad)
# No BOM: some handsets choke on one in a jad
[System.IO.File]::WriteAllLines($full, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Host ("jad written: " + $Jad + "  (jar " + $size + " bytes)")
