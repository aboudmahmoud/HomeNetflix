<#
.SYNOPSIS
  Generates real test media for NEXUS with FFmpeg: a small library covering the container/codec/subtitle matrix
  and the naming conventions the scanner must understand. Writes expected.json describing every file, then
  (with -Verify) checks each generated file with ffprobe against those expectations.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File shared\fixtures\generate-fixtures.ps1 -Verify

.NOTES
  Output: shared\fixtures\media\ (git-ignored, ~60 MB). Bitmap subtitles (PGS/VobSub) cannot be produced by FFmpeg
  and must be tested with real discs/rips.
#>
[CmdletBinding()]
param(
    [string]$OutputDir,
    [string]$Ffmpeg,
    [switch]$Verify,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 does not populate $PSScriptRoot inside param() defaults.
if (-not $OutputDir) { $OutputDir = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) 'media' }

function Find-Tool([string]$name, [string]$explicit) {
    if ($explicit) { return $explicit }
    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $winget = Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages'
    if (Test-Path $winget) {
        $found = Get-ChildItem $winget -Recurse -Filter "$name.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($found) { return $found.FullName }
    }
    throw "$name not found. Install FFmpeg (winget install Gyan.FFmpeg) or pass -Ffmpeg <path to ffmpeg.exe>."
}

$ffmpegExe = Find-Tool 'ffmpeg' $Ffmpeg
$ffprobeExe = Join-Path (Split-Path $ffmpegExe) 'ffprobe.exe'
if (-not (Test-Path $ffprobeExe)) { $ffprobeExe = Find-Tool 'ffprobe' $null }
$utf8 = New-Object System.Text.UTF8Encoding($false)

New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
$work = Join-Path $OutputDir '.work'
New-Item -ItemType Directory -Force -Path $work | Out-Null

# ---------------------------------------------------------------- subtitle sources
function Format-SrtTime([int]$sec) { '{0:00}:{1:00}:{2:00},000' -f [math]::Floor($sec / 3600), [math]::Floor(($sec % 3600) / 60), ($sec % 60) }
function Format-AssTime([int]$sec) { '{0}:{1:00}:{2:00}.00' -f [math]::Floor($sec / 3600), [math]::Floor(($sec % 3600) / 60), ($sec % 60) }

function New-Srt([string]$path, [int]$duration, [string]$prefix) {
    $sb = New-Object System.Text.StringBuilder
    $n = 1
    for ($t = 0; $t -lt $duration; $t += 5) {
        [void]$sb.AppendLine($n); [void]$sb.AppendLine("$(Format-SrtTime $t) --> $(Format-SrtTime ($t + 4))")
        [void]$sb.AppendLine("$prefix line $n"); [void]$sb.AppendLine(); $n++
    }
    [IO.File]::WriteAllText($path, $sb.ToString(), $utf8)
}

function New-Ass([string]$path, [int]$duration) {
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.AppendLine("[Script Info]`nScriptType: v4.00+`nPlayResX: 1280`nPlayResY: 720`n")
    [void]$sb.AppendLine("[V4+ Styles]`nFormat: Name, Fontname, Fontsize, PrimaryColour, OutlineColour, BackColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV")
    [void]$sb.AppendLine("Style: Default,Arial,48,&H00FFFFFF,&H00000000,&H64000000,0,0,1,2,1,2,20,20,40`n")
    [void]$sb.AppendLine("[Events]`nFormat: Layer, Start, End, Style, Text")
    $n = 1
    for ($t = 0; $t -lt $duration; $t += 5) {
        [void]$sb.AppendLine("Dialogue: 0,$(Format-AssTime $t),$(Format-AssTime ($t + 4)),Default,{\i1}Styled line $n{\i0}"); $n++
    }
    [IO.File]::WriteAllText($path, $sb.ToString(), $utf8)
}

$srtEn = Join-Path $work 'en.srt'; New-Srt $srtEn 60 'English'
$srtFr = Join-Path $work 'fr.srt'; New-Srt $srtFr 60 'Francais'
$assEn = Join-Path $work 'en.ass'; New-Ass $assEn 60

# ---------------------------------------------------------------- input helpers
function VideoIn([string]$size, [int]$dur, [int]$rate = 24) { @('-f', 'lavfi', '-i', "testsrc2=size=${size}:rate=${rate}:duration=$dur") }
function AudioIn([int]$dur, [int]$freq = 440) { @('-f', 'lavfi', '-i', "sine=frequency=${freq}:sample_rate=48000:duration=$dur") }
$x264 = @('-c:v', 'libx264', '-preset', 'veryfast', '-crf', '28', '-pix_fmt', 'yuv420p')
$x265 = @('-c:v', 'libx265', '-preset', 'ultrafast', '-crf', '30', '-x265-params', 'log-level=error')

# ---------------------------------------------------------------- fixture definitions
# expect: formatName (substring of ffprobe format_name), video codec/size, audio codecs in order, embedded subtitle codecs in order.
$fixtures = @(
    @{ path = 'Movies/Fixture Feature (2020)/Fixture Feature (2020).mp4'; purpose = 'Baseline direct play everywhere: MP4 H.264 + AAC + mov_text'
       args = (VideoIn '1280x720' 60) + (AudioIn 60) + @('-i', $srtEn, '-map', '0:v', '-map', '1:a', '-map', '2:s') + $x264 +
              @('-c:a', 'aac', '-ac', '2', '-b:a', '128k', '-c:s', 'mov_text', '-metadata:s:a:0', 'language=eng', '-metadata:s:s:0', 'language=eng')
       expect = @{ formatName = 'mp4'; video = @{ codec = 'h264'; width = 1280; height = 720 }; audio = @('aac'); subtitles = @('mov_text'); durationSec = 60 } },

    @{ path = 'Movies/Fixture Feature (2020)/Sample/sample.mkv'; purpose = 'Scanner must ignore Sample folders'
       args = (VideoIn '320x180' 3) + $x264
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 320; height = 180 }; audio = @(); subtitles = @(); durationSec = 3 } },

    @{ path = 'Movies/The.Fixture.Returns.2021.1080p.BluRay.x265-NEXUS.mkv'; purpose = 'Dotted release name; HEVC 10-bit; E-AC3 5.1 + AAC; two text subtitle tracks'
       args = (VideoIn '1920x1080' 60) + (AudioIn 60 440) + (AudioIn 60 660) + @('-i', $srtEn, '-i', $assEn,
              '-map', '0:v', '-map', '1:a', '-map', '2:a', '-map', '3:s', '-map', '4:s') + $x265 + @('-pix_fmt', 'yuv420p10le',
              '-c:a:0', 'eac3', '-ac:a:0', '6', '-b:a:0', '384k', '-c:a:1', 'aac', '-ac:a:1', '2', '-b:a:1', '128k',
              '-c:s:0', 'srt', '-c:s:1', 'ass',
              '-metadata:s:a:0', 'language=eng', '-metadata:s:a:0', 'title=Surround 5.1', '-metadata:s:a:1', 'language=jpn',
              '-metadata:s:s:0', 'language=eng', '-metadata:s:s:1', 'language=eng', '-metadata:s:s:1', 'title=Signs & Songs',
              '-disposition:a:0', 'default', '-disposition:a:1', '0')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'hevc'; width = 1920; height = 1080 }; audio = @('eac3', 'aac'); subtitles = @('subrip', 'ass'); durationSec = 60 } },

    @{ path = 'Movies/Fixture Odyssey (2019)/Fixture Odyssey (2019).webm'; purpose = 'AV1 + Opus in WebM'
       args = (VideoIn '1280x720' 20) + (AudioIn 20) + @('-c:v', 'libsvtav1', '-preset', '12', '-crf', '45', '-c:a', 'libopus', '-b:a', '96k')
       expect = @{ formatName = 'webm'; video = @{ codec = 'av1'; width = 1280; height = 720 }; audio = @('opus'); subtitles = @(); durationSec = 20 } },

    @{ path = 'Movies/Fixture Nine (2017).webm'; purpose = 'VP9 + Opus, movie file directly in library root'
       args = (VideoIn '854x480' 20) + (AudioIn 20) + @('-c:v', 'libvpx-vp9', '-deadline', 'realtime', '-cpu-used', '8', '-b:v', '500k', '-c:a', 'libopus', '-b:a', '96k')
       expect = @{ formatName = 'webm'; video = @{ codec = 'vp9'; width = 854; height = 480 }; audio = @('opus'); subtitles = @(); durationSec = 20 } },

    @{ path = 'Movies/Fixture Classic (1999).avi'; purpose = 'Legacy AVI: MPEG-4 Part 2 + MP3 (forces transcode in browsers)'
       args = (VideoIn '640x480' 20 25) + (AudioIn 20) + @('-c:v', 'mpeg4', '-vtag', 'XVID', '-q:v', '6', '-c:a', 'libmp3lame', '-b:a', '128k')
       expect = @{ formatName = 'avi'; video = @{ codec = 'mpeg4'; width = 640; height = 480 }; audio = @('mp3'); subtitles = @(); durationSec = 20 } },

    @{ path = 'Movies/Fixture Home Video (2015).mov'; purpose = 'QuickTime MOV H.264 + AAC'
       args = (VideoIn '1280x720' 20 30) + (AudioIn 20) + $x264 + @('-c:a', 'aac', '-b:a', '128k')
       expect = @{ formatName = 'mov'; video = @{ codec = 'h264'; width = 1280; height = 720 }; audio = @('aac'); subtitles = @(); durationSec = 20 } },

    @{ path = 'Movies/Fixture Surround (2018)/Fixture Surround (2018).mkv'; purpose = 'DTS 5.1 + AC3 5.1 (audio conversion for browsers/iOS)'
       args = (VideoIn '1280x720' 20) + (AudioIn 20 440) + (AudioIn 20 550) + @('-map', '0:v', '-map', '1:a', '-map', '2:a') + $x264 +
              @('-c:a:0', 'dca', '-strict', '-2', '-ac:a:0', '6', '-c:a:1', 'ac3', '-ac:a:1', '6', '-b:a:1', '448k',
                '-metadata:s:a:0', 'language=eng', '-metadata:s:a:1', 'language=fre')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 1280; height = 720 }; audio = @('dts', 'ac3'); subtitles = @(); durationSec = 20 } },

    @{ path = 'Movies/Fixture UHD (2022)/Fixture UHD (2022).mkv'; purpose = '2160p HEVC (resolution filters, transcode down-scaling)'
       args = (VideoIn '3840x2160' 6) + (AudioIn 6) + $x265 + @('-c:a', 'aac', '-b:a', '128k')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'hevc'; width = 3840; height = 2160 }; audio = @('aac'); subtitles = @(); durationSec = 6 } },

    @{ path = 'Shows/Fixture Show/Season 01/Fixture.Show.S01E01.mkv'; purpose = 'SxxEyy in season folder'
       args = (VideoIn '640x360' 30) + (AudioIn 30) + $x264 + @('-c:a', 'aac', '-b:a', '96k')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @(); durationSec = 30 } },

    @{ path = 'Shows/Fixture Show/Season 01/Fixture.Show.S01E02.mkv'; purpose = 'Next-episode ordering'
       args = (VideoIn '640x360' 30) + (AudioIn 30 500) + $x264 + @('-c:a', 'aac', '-b:a', '96k')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @(); durationSec = 30 } },

    @{ path = 'Shows/Fixture Show/Season 01/Fixture.Show.S01E03-E04.mkv'; purpose = 'Multi-episode file'
       args = (VideoIn '640x360' 30) + (AudioIn 30 520) + $x264 + @('-c:a', 'aac', '-b:a', '96k')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @(); durationSec = 30 } },

    @{ path = 'Shows/Fixture Show/Season 00/Fixture.Show.S00E01.mkv'; purpose = 'Special (season 0)'
       args = (VideoIn '640x360' 15) + (AudioIn 15) + $x264 + @('-c:a', 'aac', '-b:a', '96k')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @(); durationSec = 15 } },

    @{ path = 'Shows/Fixture Daily/Fixture.Daily.2024.03.15.mp4'; purpose = 'Date-based episode'
       args = (VideoIn '640x360' 15) + (AudioIn 15) + $x264 + @('-c:a', 'aac', '-b:a', '96k')
       expect = @{ formatName = 'mp4'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @(); durationSec = 15 } },

    @{ path = 'Anime/Fixture Anime/[NexusSubs] Fixture Anime - 01 (1080p) [ABCD1234].mkv'; purpose = 'Fansub naming, absolute episode, JPN audio, ASS subtitle'
       args = (VideoIn '640x360' 30) + (AudioIn 30) + @('-i', $assEn, '-map', '0:v', '-map', '1:a', '-map', '2:s') + $x264 +
              @('-c:a', 'aac', '-b:a', '96k', '-c:s', 'ass', '-metadata:s:a:0', 'language=jpn', '-metadata:s:s:0', 'language=eng')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @('ass'); durationSec = 30 } },

    @{ path = 'Anime/Fixture Anime/[NexusSubs] Fixture Anime - 02 (1080p) [EF567890].mkv'; purpose = 'Fansub naming, episode 2'
       args = (VideoIn '640x360' 30) + (AudioIn 30 480) + @('-i', $assEn, '-map', '0:v', '-map', '1:a', '-map', '2:s') + $x264 +
              @('-c:a', 'aac', '-b:a', '96k', '-c:s', 'ass', '-metadata:s:a:0', 'language=jpn', '-metadata:s:s:0', 'language=eng')
       expect = @{ formatName = 'matroska'; video = @{ codec = 'h264'; width = 640; height = 360 }; audio = @('aac'); subtitles = @('ass'); durationSec = 30 } }
)

# Sidecar subtitles and non-media files the scanner must handle.
$sidecars = @(
    @{ path = 'Movies/Fixture Feature (2020)/Fixture Feature (2020).en.srt'; source = $srtEn; language = 'eng'; forced = $false },
    @{ path = 'Movies/Fixture Feature (2020)/Fixture Feature (2020).fr.forced.srt'; source = $srtFr; language = 'fre'; forced = $true }
)
$ignored = @('Movies/Fixture Feature (2020)/notes.txt', 'Movies/Fixture Feature (2020)/Sample/sample.mkv')

# ---------------------------------------------------------------- generate
$generated = 0
foreach ($f in $fixtures) {
    $target = Join-Path $OutputDir ($f.path -replace '/', '\')
    if ((Test-Path -LiteralPath $target) -and -not $Force) { continue }
    New-Item -ItemType Directory -Force -Path (Split-Path $target) | Out-Null
    Write-Host "Generating $($f.path)"
    # -t caps every stream (subtitle inputs are longer than short fixtures). No -shortest: it hangs with subtitle
    # inputs in FFmpeg 7+. Encode to a .partial name and rename on success, so an interrupted run never leaves a
    # truncated file that a later run would skip as already generated.
    $partial = [IO.Path]::Combine((Split-Path $target), [IO.Path]::GetFileNameWithoutExtension($target) + '.partial' + [IO.Path]::GetExtension($target))
    $ffArgs = @('-hide_banner', '-nostdin', '-loglevel', 'error', '-y') + $f.args + @('-t', $f.expect.durationSec, $partial)
    & $ffmpegExe @ffArgs
    if ($LASTEXITCODE -ne 0) {
        Remove-Item -LiteralPath $partial -Force -ErrorAction SilentlyContinue
        throw "ffmpeg failed ($LASTEXITCODE) for $($f.path)"
    }
    Move-Item -LiteralPath $partial -Destination $target -Force
    $generated++
}
foreach ($s in $sidecars) {
    $target = Join-Path $OutputDir ($s.path -replace '/', '\')
    Copy-Item -LiteralPath $s.source -Destination $target -Force
}
[IO.File]::WriteAllText((Join-Path $OutputDir 'Movies\Fixture Feature (2020)\notes.txt'), "Not a media file.`n", $utf8)

$manifest = [ordered]@{
    generatedBy = 'shared/fixtures/generate-fixtures.ps1'
    media       = @($fixtures | ForEach-Object { [ordered]@{ path = $_.path; purpose = $_.purpose; expect = $_.expect } })
    sidecars    = @($sidecars | ForEach-Object { [ordered]@{ path = $_.path; language = $_.language; forced = $_.forced } })
    ignored     = $ignored
}
[IO.File]::WriteAllText((Join-Path $OutputDir 'expected.json'), ($manifest | ConvertTo-Json -Depth 6), $utf8)
Write-Host "Generated $generated file(s); manifest written to $(Join-Path $OutputDir 'expected.json')"

# ---------------------------------------------------------------- verify
if ($Verify) {
    $failures = @()
    foreach ($f in $fixtures) {
        $target = Join-Path $OutputDir ($f.path -replace '/', '\')
        $json = & $ffprobeExe -v error -show_entries 'format=format_name,duration:stream=codec_type,codec_name,width,height' -of json $target | Out-String | ConvertFrom-Json
        $e = $f.expect
        $video = @($json.streams | Where-Object { $_.codec_type -eq 'video' })[0]
        $audio = @($json.streams | Where-Object { $_.codec_type -eq 'audio' } | ForEach-Object { $_.codec_name })
        $subs = @($json.streams | Where-Object { $_.codec_type -eq 'subtitle' } | ForEach-Object { $_.codec_name })
        $problems = @()
        if ($json.format.format_name -notmatch [regex]::Escape($e.formatName)) { $problems += "format $($json.format.format_name) !~ $($e.formatName)" }
        if ($video.codec_name -ne $e.video.codec) { $problems += "video codec $($video.codec_name) != $($e.video.codec)" }
        if ($video.width -ne $e.video.width -or $video.height -ne $e.video.height) { $problems += "size $($video.width)x$($video.height) != $($e.video.width)x$($e.video.height)" }
        if (($audio -join ',') -ne ($e.audio -join ',')) { $problems += "audio [$($audio -join ',')] != [$($e.audio -join ',')]" }
        if (($subs -join ',') -ne ($e.subtitles -join ',')) { $problems += "subtitles [$($subs -join ',')] != [$($e.subtitles -join ',')]" }
        if ([math]::Abs([double]$json.format.duration - $e.durationSec) -gt 1.0) { $problems += "duration $($json.format.duration) != $($e.durationSec)" }
        if ($problems) { $failures += "$($f.path): $($problems -join '; ')" } else { Write-Host "OK  $($f.path)" }
    }
    if ($failures) {
        $failures | ForEach-Object { Write-Host "FAIL $_" -ForegroundColor Red }
        exit 1
    }
    Write-Host "All $($fixtures.Count) fixtures verified with ffprobe."
}
