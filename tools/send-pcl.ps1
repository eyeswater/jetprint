# 把 .pcl 文件直接打到网络打印机（JetDirect RAW 9100）
# 用法：
#   .\send-pcl.ps1 -HostName 192.168.1.50 -Port 9100 -File .\logs\artifacts\selftest-A4-600dpi-simplex.pcl
#   也接受 -Host 作为别名（注意：$Host 是 PowerShell 只读自动变量，脚本内部用 $HostName 接收）
param(
    [Parameter(Mandatory = $true)]
    [Alias('Host')]
    [string]$HostName,

    [int]$Port = 9100,

    [Parameter(Mandatory = $true)]
    [string]$File,

    [int]$TimeoutMs = 20000
)

$path = (Resolve-Path $File).Path
$size = (Get-Item $path).Length
Write-Host "→ $path ($size 字节) 发送到 ${HostName}:$Port"

$client = [System.Net.Sockets.TcpClient]::new()
try {
    $client.NoDelay = $true
    $task = $client.ConnectAsync($HostName, $Port)
    if (-not $task.Wait($TimeoutMs)) { throw "连接超时（$TimeoutMs ms）" }
    $stream = $client.GetStream()
    $stream.ReadTimeout = $TimeoutMs
    $stream.WriteTimeout = $TimeoutMs

    $bytes = [System.IO.File]::ReadAllBytes($path)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
    Write-Host "✔ 已发送 $($bytes.Length) 字节"
}
catch {
    Write-Error "发送失败：$($_.Exception.Message)"
    exit 1
}
finally {
    if ($client.Connected) { $client.Close() }
    $client.Dispose()
}
