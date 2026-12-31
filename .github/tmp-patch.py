# The runner can't open the DTEK site: load a local page with a CSRF token instead.
p='app/src/main/java/ua/svitlo/app/dtek/DtekClient.kt'
s=open(p).read()
assert s.count('web.loadUrl(PAGE)')==2
s=s.replace('web.loadUrl(PAGE)','web.loadDataWithBaseURL(PAGE, TMP_HTML, "text/html", "utf-8", PAGE)')
s=s.replace('const val SESSION_MS','val TMP_HTML = "<html><head><meta name=\\"csrf-token\\" content=\\"t\\"></head><body style=\\"background:#fff\\">" + "<p>ДТЕК тест</p>".repeat(300) + "</body></html>"\n        const val SESSION_MS',1)
open(p,'w').write(s)

import os
v=os.environ['VARIANT']
if v=='base':
    q='app/src/main/java/ua/svitlo/app/ui/ScheduleScreen.kt'
    t=open(q).read(); assert t.count('.drawWithContent {}')==1
    open(q,'w').write(t.replace('.drawWithContent {}',''))
if v=='shown':
    s=open(p).read(); assert 'csrf-token\\" content' in s
    open(p,'w').write(s.replace('csrf-token\\" content','nothing\\" content'))
