param([string]$Docker = 'docker', [string]$PipConfig)
$ErrorActionPreference = 'Stop'
[Console]::InputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()
$base = 'image-ai/pytorch:torch251-cu124-v1'
$image = 'image-ai/pytorch-sklearn:torch251-cu124-v1'
& $Docker image inspect $base | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Load the base image first: $base" }
$options = @()
if ($PipConfig) {
    $options = @('--secret', "id=pip_conf,src=$((Resolve-Path -LiteralPath $PipConfig).Path)")
}
& $Docker build --pull=false @options -f "$PSScriptRoot/Dockerfile.pytorch-sklearn" -t $image $PSScriptRoot
if ($LASTEXITCODE -ne 0) { throw 'Docker build failed' }
& $Docker image inspect $image --format '{{.Id}}'
if ($LASTEXITCODE -ne 0) { throw 'Image inspection failed' }
