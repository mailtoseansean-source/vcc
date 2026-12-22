# CI only (throwaway Windows machine): runs the exact administrator commands Sean is given, in Windows PowerShell,
# from a real copy under Program Files, and checks what they leave behind.
param([string]$Jar, [string]$Jdk)
$ErrorActionPreference = 'Continue'
$root = "$env:USERPROFILE\VCC"
$dir = 'C:\Program Files\VCC Workbench'
$copy = "$dir\$(Split-Path $Jar -Leaf)"
$java = 'C:\Program Files\VCC Test JDK\bin\java.exe'
$script:bad = 0
function Check([bool]$ok, [string]$what) { if ($ok) { "ADMIN-STEP PASS  $what" } else { "ADMIN-STEP FAIL  $what"; $script:bad++ } }
function Helper([string]$jarPath, [string[]]$more) {
  $script:text = (& $java -jar $jarPath --root $root --parent-list @more 2>&1 | Out-String)
  $script:code = $LASTEXITCODE
}
function Now { (Helper $copy @('plan')); ($script:text -split "`n" | Where-Object { $_ -match '^\s+now:' }) -join "`n" }

Copy-Item -Recurse $Jdk 'C:\Program Files\VCC Test JDK'
New-Item -ItemType Directory -Force $dir | Out-Null
Copy-Item $Jar $copy
certutil -hashfile $copy SHA256
$sha = (Get-FileHash $copy -Algorithm SHA256).Hash.ToLower()
icacls $dir
icacls $copy
$rootBefore = Test-Path $root; $dotBefore = Test-Path "$env:USERPROFILE\.vcc"

$before = Now
Check ($script:code -eq 0 -and ($before -split "`n").Count -eq 3) 'plan shows three folders'
Check (-not (Test-Path "$dir\acl-backup")) 'plan writes nothing'

Helper $Jar @('grant', '--expect-sha256', $sha)
Check ($script:code -eq 2 -and $script:text -match 'only runs from a copy') 'refused outside Program Files'
Helper $copy @('grant', '--expect-sha256', ('0' * 64))
Check ($script:code -eq 2 -and $script:text -match "doesn't match") 'refused with a wrong checksum'
icacls $copy /grant '*S-1-5-32-545:(M)' | Out-Null
Helper $copy @('grant', '--expect-sha256', $sha); $script:text
Check ($script:code -eq 2 -and $script:text -match "isn't protected") 'refused when users can change the jar'
icacls $copy /reset | Out-Null
icacls $dir /grant '*S-1-5-32-545:(OI)(CI)(M)' | Out-Null
Helper $copy @('grant', '--expect-sha256', $sha)
Check ($script:code -eq 2 -and $script:text -match "isn't protected") 'refused when users can change the folder'
icacls $dir /remove:g '*S-1-5-32-545' | Out-Null
Check ((Now) -eq $before) 'refusals changed nothing'

Helper $copy @('grant', '--expect-sha256', $sha); $script:text
Check ($script:code -eq 0) 'grant works and exits'
Start-Sleep 2
$left = Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -like '*vcc-workbench*' -and $_.Name -eq 'java.exe' }
Check (-not $left) 'no helper process is left running'
Check ((Now) -ne $before) 'grant changed the folders'
Helper $copy @('revoke', '--expect-sha256', $sha); $script:text
Check ($script:code -eq 0 -and ([regex]::Matches($script:text, 'matches the original')).Count -eq 3) 'undo matches the saved originals'
Check ((Now) -eq $before) 'plan shows exactly the permissions from the start'
Check ((Test-Path $root) -eq $rootBefore -and (Test-Path "$env:USERPROFILE\.vcc") -eq $dotBefore) 'nothing created in the user folder'
$files = @(Get-ChildItem -Recurse -File $dir | Where-Object { $_.FullName -ne $copy })
Check ($files.Count -eq 6 -and -not ($files | Where-Object { $_.Extension -ne '.sddl' })) 'the only new files are the six saved permissions'
Remove-Item -Recurse -Force $dir, 'C:\Program Files\VCC Test JDK'
"ADMIN-STEP failures: $script:bad"
exit $script:bad
