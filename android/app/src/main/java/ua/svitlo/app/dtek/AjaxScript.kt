package ua.svitlo.app.dtek

internal fun quotedJsString(value: String): String = buildString(value.length + 2) {
    append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '<' -> append("\\u003c")
            else -> append(ch)
        }
    }
    append('"')
}

/** Same POST the shutdowns page sends to /ua/ajax. [requestJson] must be a JSON object. */
internal fun ajaxScript(requestJson: String, quotedId: String): String = """
(function(){
  var req = $requestJson;
  var id = $quotedId;
  (async function(){
    try {
      var meta = document.querySelector('meta[name="csrf-token"]');
      var token = meta && meta.content ? meta.content : "";
      var urlMeta = document.querySelector('meta[name="ajaxUrl"]');
      var url = urlMeta && urlMeta.content ? urlMeta.content : "/ua/ajax";
      var body = new URLSearchParams();
      body.append("method", req.method);
      var fields = req.fields || {};
      var i = 0;
      Object.keys(fields).forEach(function(k){
        body.append("data[" + i + "][name]", k);
        body.append("data[" + i + "][value]", String(fields[k]));
        i++;
      });
      var r = await fetch(url, {
        method: "POST",
        credentials: "same-origin",
        headers: {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          "X-Requested-With": "XMLHttpRequest",
          "X-CSRF-Token": token
        },
        body: body
      });
      var text = await r.text();
      var parsed = null;
      try { parsed = JSON.parse(text); } catch (e) { parsed = null; }
      Svitlo.onResult(id, JSON.stringify({
        ok: r.ok,
        status: r.status,
        json: parsed,
        text: parsed ? "" : String(text).slice(0, 300)
      }));
    } catch (e) {
      Svitlo.onResult(id, JSON.stringify({ok: false, status: 0, text: String(e)}));
    }
  })();
})();
""".trimIndent()
