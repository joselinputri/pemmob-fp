#!/bin/bash
# Uji Api.kt + logika murni di JVM melawan backend lokal (mode memori).
#   cd backend && PORT=3999 npx tsx src/server.ts &
#   bash qa/run_jvm_tests.sh <android.jar> <json.jar> <kotlin lib dir>
set -e
ANDROID_JAR=$1; JSON_JAR=$2; KLIB=$3
ROOT=$(cd "$(dirname "$0")/.." && pwd); SRC=$ROOT/app/src/main/java/id/its/lumi
OUT=$(mktemp -d)
cat > $OUT/BuildConfig.kt <<'K'
package id.its.lumi
object BuildConfig { const val API_BASE_URL = "http://localhost:3999"; const val SUPABASE_URL = ""; const val SUPABASE_ANON_KEY = ""; const val TILE_URL = "" }
K
CP=$KLIB/kotlin-compiler-embeddable-2.0.21.jar:$KLIB/kotlin-stdlib-2.0.21.jar:$KLIB/kotlin-script-runtime-2.0.21.jar:$KLIB/kotlin-reflect-2.0.21.jar:$KLIB/kotlin-daemon-embeddable-2.0.21.jar:$KLIB/trove4j-1.0.20200330.jar:$KLIB/kotlinx-coroutines-core-jvm-1.6.4.jar:$KLIB/annotations-24.0.1.jar
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 \
  -classpath "$JSON_JAR:$ANDROID_JAR:$KLIB/kotlin-stdlib-2.0.21.jar" -d $OUT/classes \
  $SRC/core/Infra.kt $SRC/core/Ui.kt $SRC/core/Theme.kt $SRC/data/*.kt $SRC/sensors/Sensors.kt \
  $ROOT/qa/jvm/*.kt $OUT/BuildConfig.kt 2>&1 | grep -v "^Picked up" || true
# org.json asli lebih dulu di classpath; android.jar (stub) hanya supaya kelas bisa dimuat.
java -cp "$OUT/classes:$JSON_JAR:$KLIB/kotlin-stdlib-2.0.21.jar:$ANDROID_JAR" id.its.lumi.qa.ApiContractTestKt 2>&1 | grep -v "^Picked up"
