# Bot Buddy - draw the CSS mascot as PNGs for the .ico.
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File make-icon.ps1 -OutDir <dir>
param([Parameter(Mandatory=$true)][string]$OutDir)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$coral   = [System.Drawing.Color]::FromArgb(255,255,122,89)   # --coral
$coral2  = [System.Drawing.Color]::FromArgb(255,255,154,125)  # --coral-2
$cyan    = [System.Drawing.Color]::FromArgb(255,79,209,197)   # --cyan
$stem    = [System.Drawing.Color]::FromArgb(255,58,68,89)     # #3a4459
$headA   = [System.Drawing.Color]::FromArgb(255,44,52,70)     # #2c3446
$headB   = [System.Drawing.Color]::FromArgb(255,23,28,40)     # #171c28
$headLn  = [System.Drawing.Color]::FromArgb(255,58,68,89)     # #3a4459
$bodyA   = [System.Drawing.Color]::FromArgb(255,35,42,57)     # #232a39
$bodyB   = [System.Drawing.Color]::FromArgb(255,20,24,34)     # #141822
$bodyLn  = [System.Drawing.Color]::FromArgb(255,51,60,80)     # #333c50

function New-RoundPath([float]$x,[float]$y,[float]$w,[float]$h,[float]$rw,[float]$rh) {
  $p = New-Object System.Drawing.Drawing2D.GraphicsPath
  $p.AddArc($x, $y, $rw, $rh, 180, 90)
  $p.AddArc(($x+$w-$rw), $y, $rw, $rh, 270, 90)
  $p.AddArc(($x+$w-$rw), ($y+$h-$rh), $rw, $rh, 0, 90)
  $p.AddArc($x, ($y+$h-$rh), $rw, $rh, 90, 90)
  $p.CloseFigure()
  return $p
}

function Draw-Mascot([int]$s, [string]$path) {
  $bmp = New-Object System.Drawing.Bitmap($s, $s)
  $g = [System.Drawing.Graphics]::FromImage($bmp)
  $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias

  # antenna glow + ball
  $ballR = 0.062 * $s
  $glow = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(70,255,122,89))
  $g.FillEllipse($glow, (0.50*$s - 2.2*$ballR), (0.115*$s - 2.2*$ballR), (4.4*$ballR), (4.4*$ballR))
  $ball = New-Object System.Drawing.SolidBrush $coral
  $g.FillEllipse($ball, (0.50*$s - $ballR), (0.115*$s - $ballR), (2*$ballR), (2*$ballR))

  # antenna stem (ball to head top)
  $stemPen = New-Object System.Drawing.Pen($stem, [Math]::Max(1, 0.045*$s))
  $stemPen.EndCap = 'Round'
  $g.DrawLine($stemPen, (0.50*$s), (0.115*$s), (0.50*$s), (0.235*$s))

  # head
  $hx = 0.12*$s; $hy = 0.16*$s; $hw = 0.76*$s; $hh = 0.58*$s
  $headPath = New-RoundPath $hx $hy $hw $hh (0.30*$hw) (0.32*$hh)
  $headGrad = New-Object System.Drawing.Drawing2D.LinearGradientBrush (
                (New-Object System.Drawing.Point($hx,$hy)), (New-Object System.Drawing.Point(($hx+$hw),($hy+$hh))),
                $headA, $headB)
  $g.FillPath($headGrad, $headPath)
  $headPen = New-Object System.Drawing.Pen($headLn, [Math]::Max(1, 0.014*$s))
  $g.DrawPath($headPen, $headPath)

  # eyes (glow + core), head-relative like the CSS
  $ew = 0.13*$hw; $eh = 0.22*$hh; $ey = $hy + 0.40*$hh
  $eyeGlow = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(80,79,209,197))
  $eye = New-Object System.Drawing.SolidBrush $cyan
  foreach ($exr in @(0.24, 0.63)) {
    $ex = $hx + $exr*$hw
    $g.FillEllipse($eyeGlow, ($ex - 0.45*$ew), ($ey - 0.45*$eh), (1.9*$ew), (1.9*$eh))
    $g.FillEllipse($eye, $ex, $ey, $ew, $eh)
  }

  # mouth (smile arc)
  $mPen = New-Object System.Drawing.Pen($coral2, [Math]::Max(1, 0.022*$s))
  $mw = 0.16*$hw
  $mRect = [System.Drawing.RectangleF]::new(($hx + 0.42*$hw), ($hy + 0.74*$hh), $mw, (0.10*$hh))
  $g.DrawArc($mPen, $mRect, 0, 180)

  # body
  $bx = 0.26*$s; $by = 0.78*$s; $bw = 0.48*$s; $bh = 0.18*$s
  $bodyPath = New-RoundPath $bx $by $bw $bh (0.30*$bw) (0.38*$bh)
  $bodyGrad = New-Object System.Drawing.Drawing2D.LinearGradientBrush (
                (New-Object System.Drawing.Point($bx,$by)), (New-Object System.Drawing.Point($bx,($by+$bh))),
                $bodyA, $bodyB)
  $g.FillPath($bodyGrad, $bodyPath)
  $bodyPen = New-Object System.Drawing.Pen($bodyLn, [Math]::Max(1, 0.012*$s))
  $g.DrawPath($bodyPen, $bodyPath)

  $g.Dispose()
  $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
  $bmp.Dispose()
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
foreach ($size in @(256, 48, 32, 16)) {
  Draw-Mascot $size (Join-Path $OutDir "botbuddy-$size.png")
  Write-Host "drawn $size"
}
