# Convert a JPEG/PNG image into a square PNG MIDlet icon.
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File mkicon.ps1 -Src icon.jpg -Out icon.png -Size 48
#
# NOTE: PowerShell variables are case-insensitive, so local names must not
# collide with parameter names ($Src / $Out / $Size) -- that caused a
# "String has no Dispose method" error in the first version.
param(
    [Parameter(Mandatory=$true)][string]$Src,
    [Parameter(Mandatory=$true)][string]$Out,
    [int]$Size = 48
)

Add-Type -AssemblyName System.Drawing

$resolved = Resolve-Path $Src -ErrorAction SilentlyContinue
if ($null -eq $resolved) {
    Write-Error "icon source not found: $Src"
    exit 1
}

$img = $null
$bmp = $null
try {
    $img = [System.Drawing.Image]::FromFile($resolved.Path)

    $side = [Math]::Min($img.Width, $img.Height)
    if ($side -le 0) {
        Write-Error "invalid image size"
        exit 1
    }
    $cropX = [int](($img.Width - $side) / 2)
    $cropY = [int](($img.Height - $side) / 2)

    $bmp = New-Object System.Drawing.Bitmap $Size, $Size
    $canvas = [System.Drawing.Graphics]::FromImage($bmp)
    try {
        $canvas.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $canvas.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
        $canvas.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
        $destRect = New-Object System.Drawing.Rectangle 0, 0, $Size, $Size
        $cropRect = New-Object System.Drawing.Rectangle $cropX, $cropY, $side, $side
        $canvas.DrawImage($img, $destRect, $cropRect, [System.Drawing.GraphicsUnit]::Pixel)
    } finally {
        $canvas.Dispose()
    }

    $outPath = [System.IO.Path]::Combine((Get-Location).Path, $Out)
    $bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
    Write-Host ("icon written: " + $outPath + " (" + $Size + "x" + $Size + " PNG)")
} finally {
    if ($null -ne $bmp) { $bmp.Dispose() }
    if ($null -ne $img) { $img.Dispose() }
}
