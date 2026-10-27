# 下载 F4 本地 Embedding 模型（bge-small-zh-v1.5 的 ONNX 导出版）
# 模型：BAAI/bge-small-zh-v1.5（MIT）；ONNX 导出：ModelScope Xenova/bge-small-zh-v1.5
# 用法：.\scripts\download-embedding-model.ps1
# 说明：文件落在 data/models 下，已被 .gitignore 忽略，不进公开仓库。

param(
    [string]$OutDir = (Join-Path (Split-Path -Parent $PSScriptRoot) 'data\models\bge-small-zh-v1.5')
)

$ErrorActionPreference = 'Stop'

$files = @(
    @{
        Name     = 'model.onnx'
        Url      = 'https://www.modelscope.cn/api/v1/models/Xenova/bge-small-zh-v1.5/repo?Revision=master&FilePath=onnx/model.onnx'
        MinBytes = 80000000
    },
    @{
        Name     = 'tokenizer.json'
        Url      = 'https://www.modelscope.cn/api/v1/models/BAAI/bge-small-zh-v1.5/repo?Revision=master&FilePath=tokenizer.json'
        MinBytes = 300000
    }
)

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
Write-Host "目标目录: $OutDir"

foreach ($f in $files) {
    $target = Join-Path $OutDir $f.Name
    if ((Test-Path $target) -and ((Get-Item $target).Length -ge $f.MinBytes)) {
        Write-Host "[跳过] $($f.Name) 已存在"
    }
    else {
        $tmp = "$target.tmp"
        Write-Host "[下载] $($f.Name) ..."
        Invoke-WebRequest -Uri $f.Url -OutFile $tmp -UseBasicParsing -TimeoutSec 600
        $size = (Get-Item $tmp).Length
        if ($size -lt $f.MinBytes) {
            Remove-Item $tmp -Force
            throw "$($f.Name) 下载不完整：$size 字节（要求至少 $($f.MinBytes)）"
        }
        Move-Item -Force $tmp $target
        Write-Host "[完成] $($f.Name) $size 字节"
    }
}

Write-Host ''
Write-Host '文件清单与 SHA-256：'
Get-ChildItem $OutDir -File | ForEach-Object {
    $hash = (Get-FileHash -Algorithm SHA256 $_.FullName).Hash
    Write-Host ("{0}`t{1} 字节`t{2}" -f $_.Name, $_.Length, $hash)
}
