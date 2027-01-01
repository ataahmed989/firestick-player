package app.fireplayer.sports.ui

import app.fireplayer.sports.logos.LogoIntake
import app.fireplayer.ui.Accent

/**
 * What a phone's browser shows for sending logos ([LogoImport]), as the font and picture pages look. It has nothing of
 * the TV's in it but the team's name, when the window is for one ([of]). The key from the code's link goes with every
 * request; without a good one it asks for the number on the TV.
 */
object LogoPage {

    fun html(of: String?): String {
        val pack = if (of != null) "" else """<label>Choose logo pack<input id="p" type="file" accept=".zip,application/zip,application/x-zip-compressed"></label>"""
        val what = if (of != null) "Choose the logo for ${plain(of)}, a PNG." else "Choose a logo pack (.zip) or a single logo (.png)."
        return """
<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>FirePlayer logos</title>
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0b0e12;color:#f4f2ee;font:16px -apple-system,system-ui,sans-serif}
.card{width:min(88vw,380px);padding:28px 24px;border-radius:20px;background:#15191f;border:1px solid #ffffff1f;text-align:center}
h1{font-size:20px;margin:0 0 8px}p{color:#c9cdd0;margin:0 0 22px;line-height:1.4;word-break:break-word}
label,button{display:block;box-sizing:border-box;width:100%;margin:0 0 12px;padding:14px;border:0;border-radius:12px;background:${Accent.shades.css};color:#fff;font:600 16px/1.3 -apple-system,system-ui,sans-serif}
label+label,#x{background:#ffffff1f}
input{display:none}#n{display:block;box-sizing:border-box;width:100%;margin:0 0 12px;padding:12px;border:1px solid #ffffff3d;border-radius:12px;background:#0b0e12;color:#f4f2ee;font:600 24px -apple-system,system-ui,sans-serif;text-align:center;letter-spacing:4px}
.line{height:6px;margin:0 0 18px;border-radius:3px;background:#ffffff1f;overflow:hidden}.line i{display:block;height:100%;width:0;background:${Accent.shades.css}}
#s{margin:4px 0 16px;color:#c9cdd0;min-height:22px;line-height:1.4}small{color:#9aa1a7}[hidden]{display:none!important}
</style></head><body><div class="card"><h1>${if (of != null) "Send a logo" else "Send logos"} to your TV</h1>
<div id="ask" hidden><p>Type the number on your TV.</p><input id="n" inputmode="numeric" autocomplete="off" maxlength="7" aria-label="The number on your TV"><button id="go">Continue</button></div>
<div id="pick" hidden><p>$what It stays on your TV.</p>$pack<label>Choose one logo<input id="o" type="file" accept="image/png,.png"></label></div>
<div id="send" hidden><p id="f"></p><div class="line"><i id="b"></i></div><button id="x">Cancel</button></div>
<div id="s" role="status"></div><small>$RIGHTS</small></div>
<script>
(function(){
function el(i){return document.getElementById(i)}
function show(i){['ask','pick','send'].forEach(function(o){el(o).hidden=o!==i})}
function say(t){el('s').textContent=t}
function mb(n){return n<1e7?(n/1048576).toFixed(1):Math.round(n/1048576)}
var key=(/[?&]k=([0-9a-f]+)/.exec(location.search)||[])[1]||'',now=null,
GONE='Couldn\'t reach the TV. Check that its window is still open and that this phone is on the same Wi-Fi.';
function call(path,body,then,up){
var r=new XMLHttpRequest();r.open('POST',path);if(key)r.setRequestHeader('X-Key',key);
r.onload=function(){then(r.status,r.responseText)};r.onerror=function(){then(0,'')};r.onabort=function(){then(-1,'')};
if(up)r.upload.onprogress=up;r.send(body);return r}
function back(code,words){if(code===403){say(key?words:'');key='';show('ask')}else{show('pick');say(words||GONE)}}
function ready(size,then){call('/ready'+(size?'?size='+size:''),null,function(c,t){if(c===200)then();else back(c,t)})}
function send(f){
el('f').textContent=f.name;el('b').style.width='0';show('send');say('Sending…');
now=call('/upload?name='+encodeURIComponent(f.name),f,function(c,t){now=null;
if(c===200){show('');say('Received. Finish on your TV.')}
else if(c===-1){show('pick');say('Cancelled.')}
else if(c)back(c,t);
else ready(f.size,function(){show('pick');say('The transfer broke off. Choose the file again.')})
},function(e){if(!e.lengthComputable)return;el('b').style.width=100*e.loaded/e.total+'%';
say(e.loaded<e.total?mb(e.loaded)+' of '+mb(e.total)+' MB':'Checking…')})}
function pick(i,most,words){var e=el(i);if(!e)return;e.onclick=function(){e.value=''};
e.onchange=function(){var f=e.files[0];if(!f)return;if(most&&f.size>most)return say(words);say('');ready(f.size,function(){send(f)})}}
pick('p');pick('o',${LogoIntake.MOST_PICTURE},'That picture is too large. A logo can be ${LogoIntake.MOST_PICTURE shr 20} MB at most.');
el('x').onclick=function(){if(now)now.abort()};
el('go').onclick=function(){call('/code',el('n').value.replace(/[^0-9]/g,''),function(c,t){if(c===200){key=t;el('n').value='';say('');show('pick')}else say(t||GONE)})};
el('n').onkeydown=function(e){if(e.key==='Enter')el('go').click()};
ready(0,function(){show('pick')});
})();
</script></body></html>
""".trimIndent()
    }

    /** [words] as a page shows them, whatever is in them. */
    private fun plain(words: String): String = buildString {
        for (c in words) append(when (c) { '<' -> "&lt;"; '>' -> "&gt;"; '&' -> "&amp;"; '"' -> "&quot;"; '\'' -> "&#39;"; else -> c })
    }

    /** Said wherever logos are sent or kept. */
    const val RIGHTS = "Only upload logos you have permission to use."
}
