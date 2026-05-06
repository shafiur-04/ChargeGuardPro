[System.Reflection.Assembly]::LoadWithPartialName("System.Drawing") > $null
$logoSource = "C:\Users\shafi\AndroidStudioProjects\BatteryPro\app\src\main\res\drawable\app_logo_foreground.png"
$tmpSource = "C:\Users\shafi\AndroidStudioProjects\BatteryPro\app\src\main\res\drawable\app_logo_foreground_tmp.png"
Copy-Item $logoSource $tmpSource -Force
$img = [System.Drawing.Bitmap]::FromFile($tmpSource)
$bmp = New-Object System.Drawing.Bitmap($img.Width, $img.Height)
$bgColor = [System.Drawing.ColorTranslator]::FromHtml("#0A192F")
for ($y = 0; $y -lt $img.Height; $y++) {
    for ($x = 0; $x -lt $img.Width; $x++) {
        $p = $img.GetPixel($x, $y)
        $brightness = ($p.R + $p.G + $p.B) / 3
        if ($brightness -gt 240) {
            $bmp.SetPixel($x, $y, $bgColor)
        } elseif ($brightness -gt 150) {
            $factor = ($brightness - 150) / 90.0
            $r = [int]($p.R * (1 - $factor) + $bgColor.R * $factor)
            $g = [int]($p.G * (1 - $factor) + $bgColor.G * $factor)
            $b = [int]($p.B * (1 - $factor) + $bgColor.B * $factor)
            $bmp.SetPixel($x, $y, [System.Drawing.Color]::FromArgb(255, $r, $g, $b))
        } else {
            $bmp.SetPixel($x, $y, $p)
        }
    }
}
$img.Dispose()
$bmp.Save($logoSource, [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()
Remove-Item $tmpSource
$resDir = "C:\Users\shafi\AndroidStudioProjects\BatteryPro\app\src\main\res"
$scale = 0.65
$densities = @(
    @{folder = "mipmap-mdpi"; size = 48}
    @{folder = "mipmap-hdpi"; size = 72}
    @{folder = "mipmap-xhdpi"; size = 96}
    @{folder = "mipmap-xxhdpi"; size = 144}
    @{folder = "mipmap-xxxhdpi"; size = 192}
)
foreach ($density in $densities) {
    $targetDir = Join-Path $resDir $density.folder
    $img2 = [System.Drawing.Image]::FromFile($logoSource)
    $fgSize = [int]($density.size * $scale)
    $offset = [int](($density.size - $fgSize) / 2)
    # 1. Square Legacy
    $bmpSq = New-Object System.Drawing.Bitmap($density.size, $density.size)
    $gSq = [System.Drawing.Graphics]::FromImage($bmpSq)
    $gSq.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $gSq.Clear($bgColor)
    $gSq.DrawImage($img2, $offset, $offset, $fgSize, $fgSize)
    $gSq.Dispose()
    $bmpSq.Save((Join-Path $targetDir "ic_launcher.png"), [System.Drawing.Imaging.ImageFormat]::Png)
    $bmpSq.Dispose()
    # 2. Round Legacy
    $bmpRnd = New-Object System.Drawing.Bitmap($density.size, $density.size)
    $gRnd = [System.Drawing.Graphics]::FromImage($bmpRnd)
    $gRnd.Clear([System.Drawing.Color]::Transparent)
    $gRnd.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $gRnd.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $brush = New-Object System.Drawing.SolidBrush($bgColor)
    $gRnd.FillEllipse($brush, 0, 0, $density.size, $density.size)
    $gRnd.DrawImage($img2, $offset, $offset, $fgSize, $fgSize)
    $brush.Dispose()
    $gRnd.Dispose()
    $bmpRnd.Save((Join-Path $targetDir "ic_launcher_round.png"), [System.Drawing.Imaging.ImageFormat]::Png)
    $bmpRnd.Dispose()
    $img2.Dispose()
}
Write-Host "Success!"
