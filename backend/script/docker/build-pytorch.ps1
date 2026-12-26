param([string]$Docker = 'docker')
$ErrorActionPreference = 'Stop'
[Console]::InputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()
$PSDefaultParameterValues['*:Encoding'] = 'utf8'
$base = 'pytorch/pytorch:2.5.1-cuda12.4-cudnn9-runtime'
& $Docker image inspect $base *> $null
if ($LASTEXITCODE -ne 0) { throw "Load the base image first: $base" }
& $Docker build --pull=false --network=none -f "$PSScriptRoot/Dockerfile.pytorch" -t image-ai/pytorch:torch251-cu124-v1 $PSScriptRoot
if ($LASTEXITCODE -ne 0) { throw 'Docker build failed' }
& $Docker image inspect image-ai/pytorch:torch251-cu124-v1 --format '{{.Id}}'
if ($LASTEXITCODE -ne 0) { throw 'Image inspection failed' }
