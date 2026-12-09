# Packs a built app image into one portable exe (Portable.cs with the app appended as a zip), or with -NoJre one that
# carries only the app and finds Java 25 or newer on the machine.
#   powershell -File tools\deploy\pack-portable.ps1 -Image <app-image\dittoCAD> -Out <dittoCAD.exe> [-Icon <ico>] [-NoJre]
param([Parameter(Mandatory)][string]$Image, [Parameter(Mandatory)][string]$Out, [string]$Icon, [switch]$NoJre)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$cfg = Get-Content (Join-Path $Image 'app\dittoCAD.cfg')
$jar = Get-ChildItem (Join-Path $Image 'app') -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
$main = ($cfg | Where-Object { $_ -like 'app.mainclass=*' }) -replace '^app.mainclass=', ''
$options = @($cfg | Where-Object { $_ -like 'java-options=*' } | ForEach-Object { $_ -replace '^java-options=', '' } |
    Where-Object { $_ -notlike '-Djpackage.app-version=*' -and -not ($NoJre -and $_ -like '-XX:AOTCache=*') } |
    ForEach-Object { $_ -replace '\$APPDIR', '$HOME\app' })
$launch = @($options) + @('-cp', "`$HOME\app\$($jar.Name)", "main=$main") + $(if ($NoJre) { @('java=25') } else { @() })
$id = "$($jar.BaseName)-$(if ($NoJre) { 'nojre' } else { 'jre' })"
# The exe's version resource: the version the image was made with (jpackage's app-version, in its cfg) and the commit
# its jar's manifest names (Git-Commit), so Windows says which build it is.
$version = ($cfg | Where-Object { $_ -like 'java-options=-Djpackage.app-version=*' }) -replace '^java-options=-Djpackage.app-version=', ''
if (-not $version) { "no app-version in $(Join-Path $Image 'app\dittoCAD.cfg')"; exit 1 }
$jarZip = [IO.Compression.ZipFile]::OpenRead($jar.FullName)
try { $reader = New-Object IO.StreamReader($jarZip.GetEntry('META-INF/MANIFEST.MF').Open()); $manifest = $reader.ReadToEnd(); $reader.Dispose() } finally { $jarZip.Dispose() }
$commit = if ($manifest -match 'Git-Commit:\s*([0-9a-f]{40})') { $Matches[1].Substring(0, 12) } else { '' }
$numeric = (@($version -split '[^0-9]+' | Where-Object { $_ } | Select-Object -First 4) + @('0', '0', '0', '0'))[0..3] -join '.'
$attributes = @(
    '[assembly: System.Reflection.AssemblyProduct("dittoCAD")]',
    "[assembly: System.Reflection.AssemblyTitle(`"dittoCAD$(if ($NoJre) { ', on the installed Java' })`")]",
    "[assembly: System.Reflection.AssemblyVersion(`"$numeric`")]",
    "[assembly: System.Reflection.AssemblyFileVersion(`"$numeric`")]",
    "[assembly: System.Reflection.AssemblyInformationalVersion(`"$version$(if ($commit) { "+$commit" })`")]"
) -join "`n"

# The stub, compiled with Windows' own C# compiler.
$stub = "$Out.stub"
$provider = New-Object Microsoft.CSharp.CSharpCodeProvider
$compile = New-Object System.CodeDom.Compiler.CompilerParameters
$compile.GenerateExecutable = $true
$compile.OutputAssembly = $stub
$compile.ReferencedAssemblies.AddRange(@('System.dll', 'System.Core.dll', 'System.Windows.Forms.dll', 'System.IO.Compression.dll', 'System.IO.Compression.FileSystem.dll'))
$compile.CompilerOptions = '/target:winexe /platform:x64 /optimize' + $(if ($Icon -and (Test-Path $Icon)) { " /win32icon:`"$Icon`"" } else { '' })
$result = $provider.CompileAssemblyFromSource($compile, [string[]]@([IO.File]::ReadAllText((Join-Path $PSScriptRoot 'Portable.cs')), $attributes))
if ($result.Errors.HasErrors) { $result.Errors | ForEach-Object { "$_" }; exit 1 }

# The app as a zip: the image without its own launcher, or for -NoJre the jar and the native libraries alone.
$zipPath = "$Out.zip"
Remove-Item $zipPath -ErrorAction SilentlyContinue
$zip = [IO.Compression.ZipFile]::Open($zipPath, 'Create')
try {
    $root = (Resolve-Path $Image).Path.TrimEnd('\') + '\'
    $files = if ($NoJre) { @($jar.FullName) + @(Get-ChildItem $Image -Filter *.dll -File | ForEach-Object FullName) }
             else { Get-ChildItem $Image -Recurse -File | Where-Object { $_.FullName -ne (Join-Path $root 'dittoCAD.exe') } | ForEach-Object FullName }
    foreach ($f in $files) {
        $name = $f.Substring($root.Length).Replace('\', '/')
        if ($NoJre -and $name -like '*.dll') { $name = "native/$name" }
        # Jars hold compressed entries already; the rest packed fast (15 s against 33 s, the exe 7% larger).
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f, $name, $(if ($f -like '*.jar') { 'NoCompression' } else { 'Fastest' }))
    }
    $entry = $zip.CreateEntry('dittoCAD.launch')
    $w = New-Object IO.StreamWriter($entry.Open(), (New-Object Text.UTF8Encoding($false)))
    $launch | ForEach-Object { $w.WriteLine($_) }
    $w.Dispose()
} finally { $zip.Dispose() }

# stub + zip + trailer (the build's id in 64 bytes, the zip's length, the magic).
$zipLength = (Get-Item $zipPath).Length
$o = [IO.File]::Open($Out, 'Create')
try {
    foreach ($part in $stub, $zipPath) { $i = [IO.File]::OpenRead($part); $i.CopyTo($o); $i.Dispose() }
    $idBytes = New-Object byte[] 64
    $raw = [Text.Encoding]::UTF8.GetBytes($id)
    [Array]::Copy($raw, $idBytes, [Math]::Min(64, $raw.Length))
    $o.Write($idBytes, 0, 64)
    $o.Write([BitConverter]::GetBytes([long]$zipLength), 0, 8)
    $magic = [Text.Encoding]::ASCII.GetBytes('DCADPK01')
    $o.Write($magic, 0, 8)
} finally { $o.Dispose() }
Remove-Item $stub, $zipPath
"PACKED $Out ($([int]((Get-Item $Out).Length / 1MB)) MB, build $id)"
