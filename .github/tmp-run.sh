mkdir -p out
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w ua.svitlo.app.test/androidx.test.runner.AndroidJUnitRunner | tee out/result.txt
adb logcat -d -v time > out/logcat.txt
grep -E "CHECK|Svitlo|FATAL" out/logcat.txt || true
adb pull /sdcard/Android/data/ua.svitlo.app/files out/shots || true
grep -q "^OK" out/result.txt
