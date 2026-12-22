# PC only. Run from the repository root. -Baseline <dir> compares a previous
# LiveService.java / Radio.java / LiveTransfer.java snapshot on this same JVM.
param([string]$Baseline)
$ErrorActionPreference='Stop'
$j='android/src/main/java/io/github/yukurguz/sloopprojects'
$o='build/studio/pacing'
$jdk=if ($env:JAVA_HOME) {"$env:JAVA_HOME/bin"} else {"$env:LOCALAPPDATA/Programs/jdk-17/bin"}
$sdk=if ($env:ANDROID_HOME) {$env:ANDROID_HOME} else {"$env:LOCALAPPDATA/Android/Sdk"}
$api="$sdk/platforms/android-34/android.jar"
$package='io.github.yukurguz.sloopprojects'
$stubs=@{
    'Context'='package android.content; public class Context {}'
    'Service'='package android.app; public class Service extends android.content.Context {}'
    'SystemClock'='package android.os; public class SystemClock {public static long now;public static long elapsedRealtime(){return now;}public static long elapsedRealtimeNanos(){return now*1000000L;}}'
    'Looper'='package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}'
    'Handler'='package android.os; public class Handler {public Handler(Looper l){} public boolean post(Runnable r){r.run();return true;} public boolean postDelayed(Runnable r,long ms){return true;} public void removeCallbacks(Runnable r){}}'
    'IBinder'='package android.os; public interface IBinder {}'
    'Binder'='package android.os; public class Binder implements IBinder {}'
    'PowerManager'='package android.os; public class PowerManager {public static class WakeLock {public void acquire(long t){}public void release(){}public boolean isHeld(){return false;}}}'
}
New-Item -ItemType Directory -Force "$o/stub-src","$o/stubs" | Out-Null
foreach($k in $stubs.Keys){Set-Content -Encoding ASCII -Path "$o/stub-src/$k.java" -Value $stubs[$k]}
Set-Content -Encoding ASCII -Path "$o/Screen.java" -Value "package $package; class MainActivity {} class R {static class drawable {static int ic_live_status;}}"
$java=@($stubs.Keys|ForEach-Object {"$o/stub-src/$_.java"})
& "$jdk/javac.exe" -d "$o/stubs" $java
if($LASTEXITCODE){throw 'stub compiler'}
function Invoke-LivePacingTest([string]$version,[string]$source){
    $support='Protocol','LiveCatalog','LiveFiles','Library','TrainerLink','BleCapture','BleIma','CaptureSource'
    $files=@($support|ForEach-Object {"$j/$_.java"})+@('LiveService','Radio','LiveTransfer'|ForEach-Object {"$source/$_.java"})
    New-Item -ItemType Directory -Force "$o/$version" |Out-Null
    & "$jdk/javac.exe" -encoding UTF-8 -cp "$api" -d "$o/$version" "$o/Screen.java" $files
    if($LASTEXITCODE){throw 'service compiler'}
    $cp="$o/stubs;$o/$version;$api"
    & "$jdk/javac.exe" -encoding UTF-8 -cp $cp -d "$o/$version" "$PSScriptRoot/LivePacingTest.java"
    if($LASTEXITCODE){throw 'test compiler'}
    $old=($version -eq 'old')
    & "$jdk/java.exe" "-Dbaseline=$old" -cp $cp "$package.LivePacingTest" > "$o/$version.csv" 2> "$o/$version.log"
    if($LASTEXITCODE){Get-Content "$o/$version.log" -Tail 18;throw 'pacing failed'}
    Get-Content "$o/$version.log" -Tail 6
}
if ($Baseline) { Invoke-LivePacingTest 'old' $Baseline }
Invoke-LivePacingTest 'new' $j
