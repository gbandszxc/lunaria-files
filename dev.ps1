[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Position = 0)]
    [ValidateSet('help', '--help', 'devices', 'start', 'logs', 'build', 'test', 'test-inst')]
    [string]$Command = 'help',

    [Parameter(Position = 1)]
    [string]$Subcommand,

    [Alias('h')]
    [switch]$Help,

    [string]$Serial,
    [switch]$Follow,
    [string]$Class,

    [ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+$')]
    [string]$VersionName,

    [ValidateRange(1, 2100000000)]
    [int]$VersionCode
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

if ($Command -eq 'build' -and ($Help -or -not $Subcommand -or $Subcommand -eq '--help')) {
    Write-Output @'
Lunaria Files APK 打包

用法：.\dev.ps1 build <debug|release> [选项]

  debug    构建各 ABI 和通用 Debug APK
  release  使用 key.properties 构建签名的 arm64-v8a 和通用 Release APK

  -VersionName x.y.z  覆盖 Gradle 的 appVersionName
  -VersionCode <整数> 覆盖 Gradle 的 appVersionCode

示例：
  .\dev.ps1 build debug
  .\dev.ps1 build release -VersionName 0.3.1 -VersionCode 3001000

APK 输出在 app/build/outputs/apk/ 对应的 debug 或 release 目录。
'@
    return
}

if ($Help -or $Command -in 'help', '--help') {
    Write-Output @'
Lunaria Files 开发脚本

用法：.\dev.ps1 <命令> [选项]，.\dev.ps1 -h 查看帮助

  devices        列出已连接的 ADB 设备和模拟器
  start          构建 Debug APK，按设备 ABI 覆盖安装并启动应用
  logs           查看当前 Debug 应用进程的最近 100 条日志
  build <子命令> 构建 Debug 或 Release APK，运行 build -h 查看打包帮助
  test           运行 Debug JVM 单元测试
  test-inst      在设备上运行 instrumentation 测试；结束后自动重新覆盖
                 安装并启动 Debug 应用（AGP 跑完连接测试会卸载应用包）

  -Serial <序列号>   用于 start、logs、test-inst；多设备时用 devices 查找序列号
  -Class <完整类名>  用于 test-inst；只运行指定 instrumentation 测试类
  -Follow            用于 logs；持续输出，按 Ctrl+C 结束
  -VersionName x.y.z 用于构建；覆盖 Gradle 的 appVersionName
  -VersionCode <整数> 用于构建；覆盖 Gradle 的 appVersionCode

示例：
  .\dev.ps1 start -Serial emulator-5554
  .\dev.ps1 logs -Serial emulator-5554 -Follow
  .\dev.ps1 test-inst -Serial 127.0.0.1:16448 -Class com.example.SomeTest
  .\dev.ps1 build -h

设备命令需要 Android SDK 的 platform-tools 已加入 PATH。APK 输出在 app/build/outputs/apk/。
覆盖安装时，若设备上的 Debug versionCode 更高，可用 -VersionCode 指定相同或更高的构建号。
'@
    return
}

if ($Command -ne 'build' -and $PSBoundParameters.ContainsKey('Subcommand')) {
    throw "命令 '$Command' 不接受子命令。运行 .\dev.ps1 -h 查看用法。"
}
if ($Serial -and $Command -notin 'start', 'logs', 'test-inst') {
    throw '-Serial 仅用于 start、logs 和 test-inst。'
}
if ($Class -and $Command -ne 'test-inst') {
    throw '-Class 仅用于 test-inst。'
}
if ($Follow -and $Command -ne 'logs') {
    throw '-Follow 仅用于 logs。'
}
if (($VersionName -or $VersionCode) -and $Command -notin 'start', 'build') {
    throw '-VersionName 和 -VersionCode 仅用于 start 和 build。'
}

function Invoke-Native {
    param([string]$Executable)

    & $Executable @args
    if ($LASTEXITCODE -ne 0) {
        $name = [IO.Path]::GetFileName($Executable)
        throw "$name 执行失败（退出码 $LASTEXITCODE）。"
    }
}

function Invoke-Gradle {
    $options = @('--console=plain')
    if ($VersionName) { $options += "-PappVersionName=$VersionName" }
    if ($VersionCode) { $options += "-PappVersionCode=$VersionCode" }

    Push-Location -LiteralPath $PSScriptRoot
    try {
        Invoke-Native (Join-Path $PSScriptRoot 'gradlew.bat') @args @options
    } finally {
        Pop-Location
    }
}

$apkDirectory = Join-Path $PSScriptRoot 'app/build/outputs/apk'
$debugDirectory = Join-Path $apkDirectory 'debug'
$namespace = 'com.github.gbandszxc.lunariafiles'
$debugPackage = "$namespace.debug"

if ($Command -in 'devices', 'start', 'logs', 'test-inst') {
    $adb = (Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue).Source
    if (-not $adb) { throw '找不到 adb.exe，请将 Android SDK 的 platform-tools 加入 PATH。' }
}

if ($Command -in 'start', 'logs', 'test-inst') {
    $selector = @()
    if ($Serial) { $selector = @('-s', $Serial) }
    $targetSerial = (Invoke-Native $adb @selector get-serialno).Trim()
    $deviceArgs = @('-s', $targetSerial)
}

function Install-DebugAndLaunch {
    # AGP 的 connectedDebugAndroidTest 结束后会卸载应用包与测试包；
    # 验收设备必须保持应用可用，测试后统一走这里的覆盖安装与启动。
    $abi = (Invoke-Native $adb @deviceArgs shell getprop ro.product.cpu.abi).Trim()
    Invoke-Gradle ':app:assembleDebug'
    $metadata = Get-Content -LiteralPath (Join-Path $debugDirectory 'output-metadata.json') -Raw -Encoding UTF8 |
        ConvertFrom-Json
    $apk = $metadata.elements | Where-Object { $_.filters.value -contains $abi } | Select-Object -First 1
    if (-not $apk) {
        $apk = $metadata.elements | Where-Object type -eq 'UNIVERSAL' | Select-Object -First 1
    }
    if (-not $apk) { throw "找不到适用于 $abi 的 Debug APK。" }

    Invoke-Native $adb @deviceArgs install -r (Join-Path $debugDirectory $apk.outputFile)
    Invoke-Native $adb @deviceArgs shell am start -W -n "$debugPackage/$namespace.MainActivity"
}

switch ($Command) {
    'devices' {
        Invoke-Native $adb devices -l
    }
    'start' {
        Install-DebugAndLaunch
    }
    'logs' {
        $processIds = & $adb @deviceArgs shell pidof $debugPackage
        if ($LASTEXITCODE -ne 0 -or -not $processIds) {
            throw '未能获取 Debug 应用的进程 ID，请先用 start 启动应用。'
        }
        $appProcessId = ($processIds -split '\s+')[0]
        $tail = if ($Follow) { '-T' } else { '-t' }
        Invoke-Native $adb @deviceArgs logcat "--pid=$appProcessId" $tail 100
    }
    'build' {
        switch ($Subcommand) {
            'debug' {
                Invoke-Gradle ':app:assembleDebug'
                Write-Host "Debug APK 输出目录：$debugDirectory"
            }
            'release' {
                if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'key.properties') -PathType Leaf)) {
                    throw '缺少 key.properties，请先配置 Release 签名。'
                }
                Invoke-Gradle ':app:validateSigningRelease' ':app:assembleRelease'
                Write-Host "Release APK 输出目录：$(Join-Path $apkDirectory 'release')"
            }
            default {
                throw "未知打包子命令 '$Subcommand'。运行 .\dev.ps1 build -h 查看用法。"
            }
        }
    }
    'test' {
        Invoke-Gradle ':app:testDebugUnitTest'
    }
    'test-inst' {
        # ANDROID_SERIAL 让 Gradle 只在选定设备上跑连接测试。
        $env:ANDROID_SERIAL = $targetSerial
        $runnerArgs = @()
        if ($Class) { $runnerArgs += "-Pandroid.testInstrumentationRunnerArguments.class=$Class" }
        Invoke-Gradle ':app:connectedDebugAndroidTest' @runnerArgs
        Write-Host 'instrumentation 测试结束；AGP 已卸载应用包，正在重新覆盖安装并启动……'
        Install-DebugAndLaunch
    }
}
