set +e
mkdir -p out; P=ua.svitlo.app
adb root; sleep 3; adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell cmd uimode night yes
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
now=$(date +%s)000; day=$(TZ=Europe/Kyiv date +%F)
python3 - "$now" "$day" > seed.json <<'P'
import json,sys
a={"id":"a","name":"Дім","city":"м. Вишневе","street":"вул. Тестова","house":"1"}
s={"schedule":{"lines":[{"name":"Графік","days":[{"date":sys.argv[2],"slots":["yes","no"]*12}]}]},"savedAt":int(sys.argv[1])}
print(json.dumps({"addresses":[a],"guestAddresses":[a],"schedules":{"a":s}}))
P
D=/data/data/$P/files
adb push seed.json /data/local/tmp/seed.json
adb shell "run-as $P mkdir -p files; run-as $P cp /data/local/tmp/seed.json files/svitlo.json"
open_app(){ adb shell am start -n $P/.MainActivity -a android.intent.action.MAIN -c android.intent.category.LAUNCHER >/dev/null; }
shot(){ adb exec-out screencap -p > out/$1.png; m=$(ffmpeg -v error -i out/$1.png -vf "crop=iw:ih*0.6:0:ih*0.15,scale=1:1,format=gray" -f rawvideo - | od -An -tu1); echo "RESULT $1 brightness $m pid $(adb shell pidof $P)" | tee -a out/result.txt; }
rec(){ adb shell screenrecord --time-limit 8 /sdcard/r.mp4 & }
endrec(){ wait; adb pull /sdcard/r.mp4 out/$1.mp4 >/dev/null; }
adb logcat -c
open_app; sleep 15; shot 00-first
back(){ adb shell input keyevent KEYCODE_HOME; sleep 4; eval "$2"; sleep 2; rec; sleep 2; [ "$3" = recents ] && { adb shell input keyevent KEYCODE_APP_SWITCH; sleep 2; adb shell input keyevent KEYCODE_APP_SWITCH; } || open_app; sleep 1; shot $1-1s; sleep 4; shot $1-5s; endrec $1; }
back 01-home true
back 02-home true
back 03-recents true recents
back 04-trim "adb shell am send-trim-memory $P COMPLETE" 
back 05-trimrecents "adb shell am send-trim-memory $P COMPLETE" recents
back 06-renderer "adb shell 'pkill -f webview.*sandboxed; pkill -f sandboxed_process'"
sleep 25; shot 06-renderer-30s
back 07-renderer-recents "adb shell 'pkill -f sandboxed_process'" recents
back 08-killed "adb shell am kill $P" recents
back 09-day "adb shell cmd uimode night no; sleep 3; adb shell cmd uimode night yes"
back 10-screenoff "adb shell input keyevent KEYCODE_SLEEP; sleep 5; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard"
adb shell setprop debug.x 1
back 11-long "sleep 90"
back 12-long-trim "sleep 20; adb shell am send-trim-memory $P COMPLETE; sleep 40" recents
adb logcat -d -v time > out/logcat.txt
adb shell dumpsys activity exit-info $P > out/exit.txt
grep -E "Svitlo|chromium|FATAL|cr_" out/logcat.txt | cut -c1-240 | tail -60
cat out/result.txt
