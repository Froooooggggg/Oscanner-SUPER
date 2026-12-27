param([Parameter(Mandatory)][string]$Serial)
$adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe' } else { 'adb' }
$events = & $adb -s $Serial logcat -d -v time -s ScannerOCR:I | ForEach-Object {
    if ($_ -match 'job=(\w+) engine=(\w+) event=(\w+) ms=(\d+)(?: cpu=(\d+) tokens=(\d+))?') {
        [pscustomobject]@{Time=$_.Substring(0,18); Job=$Matches[1]; Engine=$Matches[2]; Phase=$Matches[3]; Seconds=[long]$Matches[4]/1000; CpuSeconds=[long]$Matches[5]/1000; Tokens=$Matches[6]}
    }
}
if ($LASTEXITCODE) { throw 'Could not read device logs.' }
foreach ($group in ($events | Group-Object Job)) {
    $group.Group | Format-Table -AutoSize
    foreach ($phase in 'image', 'prefill', 'decode') {
        $first = $group.Group | Where-Object Phase -eq $phase | Select-Object -First 1
        if (!$first) { continue }
        $end = $group.Group | Where-Object { $_.Seconds -gt $first.Seconds -and $_.Phase -ne $phase -and $_.Phase -notlike 'backend_*' } | Select-Object -First 1
        if ($end) { '{0} to {1}: {2:N2} s' -f $phase, $end.Phase, ($end.Seconds - $first.Seconds) }
    }
    $image = @($group.Group | Where-Object Phase -eq 'image')
    if ($image.Count -gt 1) {
        $wall = $image[-1].Seconds - $image[0].Seconds
        if ($wall -gt 0) {
            $cores = ($image[-1].CpuSeconds - $image[0].CpuSeconds) / $wall
            'Image phase sampled CPU usage: {0:N2} cores' -f $cores
        }
    }
}
