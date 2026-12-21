Add-Type -AssemblyName System.Drawing
$target=[IO.File]::Create((Join-Path (Get-Location) 'build\WebNet.ico'))
$w=[IO.BinaryWriter]::new($target)
try {
    $w.Write([uint16]0);$w.Write([uint16]1);$w.Write([uint16]1)
    $w.Write([uint32]0);$w.Write([uint16]1);$w.Write([uint16]32)
    $bmp=[Drawing.Bitmap]::new(256,256)
    $g=[Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode='AntiAlias'
    $g.Clear([Drawing.Color]::FromArgb(0,103,192))
    $p=[Drawing.Pen]::new([Drawing.Color]::FromArgb(255,255,255),23)
    $p.LineJoin='Round';$p.StartCap='Round';$p.EndCap='Round'
    $g.DrawLines($p,[Drawing.Point[]]@([Drawing.Point]::new(42,80),[Drawing.Point]::new(86,187),
        [Drawing.Point]::new(128,111),[Drawing.Point]::new(170,187),[Drawing.Point]::new(214,80)))
    $g.FillEllipse([Drawing.Brushes]::LightBlue,110,47,36,36)
    $stream=[IO.MemoryStream]::new()
    $bmp.Save($stream,[Drawing.Imaging.ImageFormat]::Png)
    $w.Write([uint32]$stream.Length);$w.Write([uint32]22);$w.Write($stream.ToArray())
    $g.Dispose();$p.Dispose();$bmp.Dispose();$stream.Dispose()
} finally {$w.Dispose();$target.Dispose()}
