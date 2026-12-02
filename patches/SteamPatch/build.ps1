param(
    [string]$Configuration = 'Release',
    [string]$OutputArchive
)

$ErrorActionPreference = 'Stop'
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
if (!$OutputArchive) {
    $OutputArchive = Join-Path $repoRoot 'app/src/main/assets/patches/com.app.ralaunch.tmodloader.steam.zip'
}
dotnet build (Join-Path $PSScriptRoot 'SteamPatch.csproj') -c $Configuration -v:minimal
if ($LASTEXITCODE -ne 0) { throw 'SteamPatch build failed' }

$assembly = Join-Path $PSScriptRoot "bin/$Configuration/net8.0/SteamPatch.dll"
$parent = Split-Path ([IO.Path]::GetFullPath($OutputArchive)) -Parent
[IO.Directory]::CreateDirectory($parent) | Out-Null
Compress-Archive -LiteralPath (Join-Path $PSScriptRoot 'patch.json'), $assembly -DestinationPath $OutputArchive -Force
Write-Output "Packaged: $OutputArchive"
