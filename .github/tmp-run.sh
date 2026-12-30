mkdir -p out
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w ua.svitlo.app.test/androidx.test.runner.AndroidJUnitRunner | tee out/result.txt
adb logcat -d -v time > out/logcat.txt
echo "=== CHECK"; grep -E "I/CHECK|W/Svitlo|E/Svitlo" out/logcat.txt || true
echo "=== CRASH"; adb logcat -d -b crash | tail -60
echo "=== APP"; grep -E "ua\.svitlo|chromium|cr_|WebView|AndroidRuntime|libc  |DEBUG  |TestRunner" out/logcat.txt | grep -v "I/CHECK" | cut -c1-260 | tail -90
adb pull /sdcard/Android/data/ua.svitlo.app/files out/shots || true
grep -q "^OK" out/result.txt
