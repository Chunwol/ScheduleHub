param([string]$SourceRoot)
$ErrorActionPreference = 'Stop'
$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$manifest = Get-Content -Raw -LiteralPath (Join-Path $projectRoot 'config/model-assets.json') | ConvertFrom-Json
foreach ($asset in $manifest) {
    $target = [IO.Path]::GetFullPath((Join-Path $projectRoot $asset.path))
    if (-not $target.StartsWith($projectRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw "프로젝트 밖의 경로입니다: $($asset.path)"
    }
    if (-not (Test-Path -LiteralPath $target)) {
        if (-not $SourceRoot) { throw "모델이 없습니다: $($asset.path). -SourceRoot에 모델 묶음의 상위 폴더를 지정하세요." }
        $source = Join-Path $SourceRoot $asset.path
        if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw "원본이 없습니다: $source" }
        if ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $asset.sha256) { throw "원본 해시가 다릅니다: $($asset.path)" }
        New-Item -ItemType Directory -Path (Split-Path $target) -Force | Out-Null
        Copy-Item -LiteralPath $source -Destination ($target + '.part')
        if ((Get-FileHash -LiteralPath ($target + '.part') -Algorithm SHA256).Hash -ne $asset.sha256) { throw '복사된 모델을 확인하지 못했습니다' }
        Move-Item -LiteralPath ($target + '.part') -Destination $target
    }
    if ((Get-Item -LiteralPath $target).Length -ne $asset.bytes -or
        (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash -ne $asset.sha256) {
        throw "파일이 검증된 모델과 다릅니다. 기존 파일은 덮어쓰지 않았습니다: $($asset.path)"
    }
    Write-Host "확인: $($asset.path)"
}
Write-Host '모델 준비가 끝났습니다. 빌드하면 APK에 포함됩니다.'
