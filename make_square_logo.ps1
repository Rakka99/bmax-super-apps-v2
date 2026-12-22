Add-Type -AssemblyName System.Drawing
$imgPath = 'c:\Users\Administrator\Documents\antigravity\mysterious-rutherford\Bmax Super Apps V2\app\src\main\res\drawable\ic_pln_logo.png'
$tempPath = 'c:\Users\Administrator\Documents\antigravity\mysterious-rutherford\Bmax Super Apps V2\app\src\main\res\drawable\ic_pln_logo_temp.png'

$img = [System.Drawing.Bitmap]::FromFile($imgPath)
$cropX = 99
$cropY = 96
$cropSize = 800

$rect = New-Object System.Drawing.Rectangle($cropX, $cropY, $cropSize, $cropSize)
$cropped = $img.Clone($rect, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$img.Dispose()

$cropped.Save($tempPath, [System.Drawing.Imaging.ImageFormat]::Png)
$cropped.Dispose()

Remove-Item $imgPath
Move-Item $tempPath $imgPath

Write-Host "Successfully generated 800x800 perfect square ic_pln_logo.png!"
