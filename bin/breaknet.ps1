if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    [Console]::Error.WriteLine('breaknet requires java 21 or newer')
    exit 127
}
& java -jar (Join-Path $PSScriptRoot 'breaknet.jar') @args
exit $LASTEXITCODE
