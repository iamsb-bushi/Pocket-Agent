param([string]$Ndk = 'D:\Android\Sdk\ndk\26.1.10909125')
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$compiler=Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android26-clang.cmd'
$output=Join-Path $root 'app\src\main\jniLibs\arm64-v8a\liblinux_exec.so'
& $compiler -O2 -Wall -Wextra -Werror -fPIE -pie '-Wl,-z,max-page-size=16384' '-Wl,--build-id=none' (Join-Path $root 'app\src\main\cpp\linux_exec.c') -o $output
if($LASTEXITCODE -ne 0){throw 'Launcher compile failed'}
Get-FileHash -LiteralPath $output -Algorithm SHA256
