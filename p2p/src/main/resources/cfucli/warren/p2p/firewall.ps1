$fw = New-Object -ComObject HNetCfg.FwPolicy2
$current = $fw.CurrentProfileTypes
foreach ($bit in 1, 2, 4) {
    if ($current -band $bit) { "profile|$bit|$($fw.FirewallEnabled($bit))|$($fw.BlockAllInboundTraffic($bit))" }
}
$fw.Rules | Where-Object { $_.ApplicationName -ieq $program -and $_.Direction -eq 1 -and $_.Enabled } |
    ForEach-Object { "rule|$($_.Action)|$($_.Profiles)|$($_.Protocol)" }
$groups = & (Join-Path $env:SystemRoot 'System32\whoami.exe') /groups
"admin|$([bool]($groups -match 'S-1-5-32-544'))"
