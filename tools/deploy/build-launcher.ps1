# Compiles Launcher.cs into the small dittoCAD.exe that starts the current app image, with Windows' own C# compiler.
# -Version is the app images' version (jpackage's app-version, in an image's app\dittoCAD.cfg): the exe's version
# resource carries it, with the product name and a description.
#   powershell -File tools\deploy\build-launcher.ps1 -Out <dittoCAD.exe> -Version <app-version> [-Icon <ico>]
param([Parameter(Mandatory)][string]$Out, [Parameter(Mandatory)][string]$Version, [string]$Icon)
$numeric = (@($Version -split '[^0-9]+' | Where-Object { $_ } | Select-Object -First 4) + @('0', '0', '0', '0'))[0..3] -join '.'
$attributes = @(
    '[assembly: System.Reflection.AssemblyProduct("dittoCAD")]',
    '[assembly: System.Reflection.AssemblyTitle("dittoCAD")]',
    "[assembly: System.Reflection.AssemblyVersion(`"$numeric`")]",
    "[assembly: System.Reflection.AssemblyFileVersion(`"$numeric`")]",
    "[assembly: System.Reflection.AssemblyInformationalVersion(`"$Version`")]"
) -join "`n"
$provider = New-Object Microsoft.CSharp.CSharpCodeProvider
$options = New-Object System.CodeDom.Compiler.CompilerParameters
$options.GenerateExecutable = $true
$options.OutputAssembly = $Out
$options.ReferencedAssemblies.AddRange(@('System.dll', 'System.Windows.Forms.dll'))
$options.CompilerOptions = '/target:winexe' + $(if ($Icon -and (Test-Path $Icon)) { " /win32icon:`"$Icon`"" } else { '' })
$result = $provider.CompileAssemblyFromSource($options, [string[]]@([IO.File]::ReadAllText((Join-Path $PSScriptRoot 'Launcher.cs')), $attributes))
if ($result.Errors.HasErrors) { $result.Errors | ForEach-Object { "$_" }; exit 1 }
"built $Out"
