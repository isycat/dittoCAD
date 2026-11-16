# Compiles Launcher.cs into the small dittoCAD.exe that starts the current app image, with Windows' own C# compiler.
param([Parameter(Mandatory)][string]$Out, [string]$Icon)
$provider = New-Object Microsoft.CSharp.CSharpCodeProvider
$options = New-Object System.CodeDom.Compiler.CompilerParameters
$options.GenerateExecutable = $true
$options.OutputAssembly = $Out
$options.ReferencedAssemblies.AddRange(@('System.dll', 'System.Windows.Forms.dll'))
$options.CompilerOptions = '/target:winexe' + $(if ($Icon -and (Test-Path $Icon)) { " /win32icon:`"$Icon`"" } else { '' })
$result = $provider.CompileAssemblyFromFile($options, (Join-Path $PSScriptRoot 'Launcher.cs'))
if ($result.Errors.HasErrors) { $result.Errors | ForEach-Object { "$_" }; exit 1 }
"built $Out"
