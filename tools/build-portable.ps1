# 一键打包 PixGo 便携版：前端构建 -> 打进 jar -> jlink 精简运行时 -> jpackage -> 压缩包
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$javaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'D:\Computer Program\Java' }
$jpackage = Join-Path $javaHome 'bin\jpackage.exe'
if (-not (Test-Path $jpackage)) { throw "找不到 jpackage：$jpackage（请设置 JAVA_HOME 到 JDK 21+）" }

# 版本号唯一来源：pixgoBackend\pom.xml 的 <version>
$version = ([xml](Get-Content (Join-Path $root 'pixgoBackend\pom.xml'))).project.version
$jarName = "pixgo-backend-$version.jar"
Write-Host "PixGo 版本：$version" -ForegroundColor Cyan

Write-Host '[1/5] 构建前端' -ForegroundColor Cyan
Push-Location (Join-Path $root 'pixgoFountend')
npm run build
Pop-Location

Write-Host '[2/5] 前端产物打进后端 static 并打 jar' -ForegroundColor Cyan
$static = Join-Path $root 'pixgoBackend\src\main\resources\static'
Remove-Item "$static\*" -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory $static -Force | Out-Null
Copy-Item (Join-Path $root 'pixgoFountend\dist\*') $static -Recurse -Force
$env:JAVA_HOME = $javaHome
Push-Location (Join-Path $root 'pixgoBackend')
& '.\mvnw.cmd' -B -DskipTests package
Pop-Location

Write-Host '[3/5] 准备打包输入与精简运行时' -ForegroundColor Cyan
$build = Join-Path $root 'build'
Remove-Item $build -Recurse -Force -ErrorAction SilentlyContinue
$stage = Join-Path $build 'app'
New-Item -ItemType Directory $stage -Force | Out-Null
Copy-Item (Join-Path $root "pixgoBackend\target\$jarName") $stage
$modules = 'java.base,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.crypto.ec,jdk.unsupported,jdk.zipfs'
& (Join-Path $javaHome 'bin\jlink.exe') --add-modules $modules --output (Join-Path $build 'runtime') --strip-debug --no-header-files --no-man-pages --compress=2

Write-Host '[4/5] jpackage 生成 app-image' -ForegroundColor Cyan
$dist = Join-Path $root 'dist'
Remove-Item $dist -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory $dist -Force | Out-Null
# --win-console：启动时先在这个命令行窗口里检查更新（有新版问 Y/N），也是运行日志的出口
& $jpackage --type app-image --name PixGo --app-version $version --runtime-image (Join-Path $build 'runtime') --input $stage --main-jar $jarName --main-class 'org.springframework.boot.loader.launch.JarLauncher' --java-options '-Dfile.encoding=UTF-8' --java-options '-Xmx512m' --win-console --dest $dist
Copy-Item (Join-Path $PSScriptRoot 'package-readme.md') (Join-Path $dist 'PixGo\README.md') -Force
Copy-Item (Join-Path $PSScriptRoot 'update.properties') (Join-Path $dist 'PixGo\update.properties') -Force

Write-Host '[5/5] 压缩' -ForegroundColor Cyan
$zip = Join-Path $dist "PixGo-$version-win64.zip"
Compress-Archive -Path (Join-Path $dist 'PixGo') -DestinationPath $zip -CompressionLevel Optimal
$size = [math]::Round((Get-Item $zip).Length / 1MB, 1)
Write-Host "完成：$zip（$size MB）" -ForegroundColor Green
