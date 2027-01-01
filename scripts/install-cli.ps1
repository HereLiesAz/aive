# Installs aive and aive-cli for this user, with their own Java runtime (docs/CLI.md).
# With -Archive, installs that file; otherwise the newest release's.
param([string]$Archive)
$ErrorActionPreference = 'Stop'
$root = if ($env:AIVE_CLI_HOME) { $env:AIVE_CLI_HOME } else { Join-Path $env:LOCALAPPDATA 'Programs\aive-cli' }
# Only an earlier install is ever replaced.
if ((Test-Path $root) -and -not (Test-Path (Join-Path $root 'runtime')) -and (Get-ChildItem -Force $root)) {
    throw "$root is not empty and is not an aive install."
}
$tmp = Join-Path ([IO.Path]::GetTempPath()) ('aive-cli-' + [guid]::NewGuid())
New-Item -ItemType Directory $tmp | Out-Null
try {
    if (-not $Archive) {
        $releases = Invoke-RestMethod 'https://api.github.com/repos/HereLiesAz/aive/releases?per_page=100'
        $asset = $releases | ForEach-Object { $_.assets } |
            Where-Object { $_.name -match '^aive-cli-[\d.]+-windows-x86_64\.tar\.gz$' } |
            Sort-Object { [version]($_.name -replace '^aive-cli-([\d.]+)-.*$', '$1') } |
            Select-Object -Last 1
        if (-not $asset) { throw 'No release has a Windows package yet.' }
        $Archive = Join-Path $tmp 'aive-cli.tar.gz'
        Invoke-WebRequest $asset.browser_download_url -OutFile $Archive -UseBasicParsing
    }
    # Windows' own tar: another on PATH may read "C:" as a host name.
    & "$env:SystemRoot\System32\tar.exe" -xzf (Resolve-Path $Archive).Path -C $tmp
    if ($LASTEXITCODE) { throw 'The archive could not be unpacked.' }
    if (Test-Path $root) { Remove-Item -Recurse -Force $root }
    New-Item -ItemType Directory -Force (Split-Path $root) | Out-Null
    Move-Item (Join-Path $tmp 'aive-cli') $root
} finally {
    Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
$bin = Join-Path $root 'bin'
$path = [Environment]::GetEnvironmentVariable('Path', 'User')
if (($path -split ';') -notcontains $bin) {
    [Environment]::SetEnvironmentVariable('Path', ((@($path, $bin) | Where-Object { $_ }) -join ';'), 'User')
    Write-Host "Added $bin to your PATH. Open a new terminal."
}
Write-Host 'Installed aive and aive-cli.'
