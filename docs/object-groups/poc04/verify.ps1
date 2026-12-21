$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path "$PSScriptRoot/../../..").Path
$plugins = Join-Path $repo 'deploy/cloudbeaver/server/plugins'
$graphql = Get-Item "$plugins/org.jkiss.bundle.graphql_*/lib"
$utils = Get-Item "$plugins/org.jkiss.utils_*.jar"
if (@($graphql).Count -ne 1 -or @($utils).Count -ne 1) { throw 'Expected one local CE distribution' }
$classpath = "$repo/server/drivers/h2_v2/lib/h2-legacy-2.jar;$($utils.FullName);$($graphql.FullName)/*"
$work = New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ("cb-poc04-" + [guid]::NewGuid()))
try {
    Push-Location $work.FullName
    try {
        javac -encoding UTF-8 -cp $classpath -d . "$PSScriptRoot/GroupStore.java" "$PSScriptRoot/Verify.java"
        if ($LASTEXITCODE) { throw 'Compilation failed' }
        foreach ($phase in 'seed','reopen','rollback') {
            java -cp ".;$classpath" Verify $PSScriptRoot $phase
            if ($LASTEXITCODE) { throw "Failed phase: $phase" }
            Write-Output "PASS $phase"
        }
    } finally {
        Pop-Location
    }
} finally {
    if ($work.Parent.FullName -eq [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetTempPath()) -and $work.Name -match '^cb-poc04-[a-f0-9-]{36}$') {
        Remove-Item -LiteralPath $work.FullName -Recurse
    }
}
