package com.cyj265.iptvplayer.data

import fi.iki.elonen.NanoHTTPD

/**
 * 后台管理器：局域网管理服务。
 *
 * 机顶盒上起一个轻量 HTTP 服务（端口 1919），手机与盒子同一局域网时，
 * 打开 http://<盒子IP>:1919/ 即可（已开放访问，无需令牌）：
 * - 查看订阅源列表，逐个「使用」切换 / 「删除」；
 * - 新增订阅源（输入地址直接添加）；
 * - 批量编辑订阅源、设置节目指南（EPG/XMLTV）；
 * - 直接播放任意直播流。
 * 所有操作立即作用到盒子并自动刷新播放列表。
 *
 * 页面为内嵌 HTML（深色，适配手机浏览器），不依赖外部资源。
 */
class LanRemoteServer(
    private val onSave: (sources: List<String>, epgUrl: String?) -> Unit,
    private val onSwitch: (index: Int) -> Unit,
    private val onDelete: (index: Int) -> Unit,
    private val onAdd: (url: String) -> Unit,
    private val onPlayDirect: (String) -> Unit,
    private val getStateJson: () -> String,
    private val token: String,
    port: Int = 1919
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        // 已按需求开放：局域网内任意设备直接访问 http://<盒子IP>:1919/ 即可管理，无需令牌。
        return try {
            when (session.uri) {
                "/", "" -> html(Response.Status.OK, pageHtml)
                "/api/state" -> newFixedLengthResponse(
                    Response.Status.OK, "application/json; charset=utf-8", getStateJson()
                )
                "/api/save" -> handleSave(session)
                "/api/add" -> handleAdd(session)
                "/api/switch" -> handleSwitch(session)
                "/api/delete" -> handleDelete(session)
                "/api/play" -> handlePlay(session)
                else -> newFixedLengthResponse(
                    Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "404"
                )
            }
        } catch (e: Exception) {
            newFixedLengthResponse(
                Response.Status.BAD_REQUEST, "text/plain; charset=utf-8",
                "bad request: " + e.message
            )
        }
    }

    private fun html(status: Response.Status, body: String): Response =
        newFixedLengthResponse(status, "text/html; charset=utf-8", body)

    private fun form(session: IHTTPSession): Map<String, String> {
        val fields = HashMap<String, String>()
        session.parseBody(fields)
        val out = HashMap<String, String>()
        for ((k, v) in session.parms) out[k] = v ?: ""
        for ((k, v) in fields) {
            if (k.startsWith("NanoHttpd")) continue
            out[k] = v ?: ""
        }
        return out
    }

    private fun json(status: Response.Status, msg: String, ok: Boolean = true): Response {
        val safe = msg.replace("\"", "'")
        val body = "{\"ok\":$ok,\"msg\":\"$safe\"}"
        return newFixedLengthResponse(status, "application/json; charset=utf-8", body)
    }

    private fun handleSave(session: IHTTPSession): Response {
        val f = form(session)
        val sources = (f["sources"] ?: "")
            .split("\n", "\r\n")
            .map { it.trim() }
            .filter { it.startsWith("http") }
        val epg = f["epg"]?.trim()?.ifEmpty { null }
        if (sources.isEmpty()) {
            return json(Response.Status.BAD_REQUEST, "未保存：请至少填写一个有效的订阅源（http 开头）", false)
        }
        onSave(sources, epg)
        return json(Response.Status.OK, "已保存 ${sources.size} 个订阅源，盒子正在刷新…")
    }

    private fun handleAdd(session: IHTTPSession): Response {
        val url = (form(session)["url"] ?: "").trim()
        if (!url.startsWith("http")) {
            return json(Response.Status.BAD_REQUEST, "请填写有效的订阅源地址（http 开头）", false)
        }
        onAdd(url)
        return json(Response.Status.OK, "已添加订阅源")
    }

    private fun handleSwitch(session: IHTTPSession): Response {
        val i = (form(session)["i"] ?: "").trim().toIntOrNull()
            ?: return json(Response.Status.BAD_REQUEST, "缺少下标", false)
        onSwitch(i)
        return json(Response.Status.OK, "已切换订阅源 ${i + 1}")
    }

    private fun handleDelete(session: IHTTPSession): Response {
        val i = (form(session)["i"] ?: "").trim().toIntOrNull()
            ?: return json(Response.Status.BAD_REQUEST, "缺少下标", false)
        onDelete(i)
        return json(Response.Status.OK, "已删除订阅源 ${i + 1}")
    }

    private fun handlePlay(session: IHTTPSession): Response {
        val url = (form(session)["url"] ?: "").trim()
        if (!url.startsWith("http")) {
            return json(Response.Status.BAD_REQUEST, "请输入有效的直播流地址（http 开头）", false)
        }
        onPlayDirect(url)
        return json(Response.Status.OK, "已开始播放，返回盒子即可观看")
    }

    private val pageHtml: String = """
        <!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>栖木IPTV · 后台管理器</title>
        <style>
        body{background:#0e1116;color:#e8ecf2;font-family:-apple-system,"PingFang SC","Microsoft YaHei",sans-serif;max-width:600px;margin:20px auto;padding:0 16px}
        h1{font-size:21px;margin:8px 0}
        .sub{color:#9aa3b0;font-size:13px;margin-bottom:18px}
        .card{background:#1a1e24;border-radius:14px;padding:18px;margin-bottom:14px}
        .card h2{font-size:15px;color:#7cb0ff;margin:0 0 10px}
        label{display:block;font-size:13px;color:#9aa3b0;margin:10px 0 6px}
        textarea,input[type=text]{width:100%;box-sizing:border-box;background:#101216;color:#e8ecf2;border:1px solid #2a2f38;border-radius:8px;padding:11px;font-size:14px;margin-bottom:6px}
        textarea{min-height:110px;line-height:1.7}
        button{background:#2f7cf6;color:#fff;border:0;border-radius:8px;padding:10px 14px;font-size:14px;margin-top:6px}
        button.gray{background:#232830;color:#e8ecf2}
        button.danger{background:#40222a;color:#ff8a8a}
        button.full{width:100%;padding:13px}
        button:disabled{opacity:.45}
        .row{display:flex;align-items:center;gap:8px;background:#101216;border-radius:10px;padding:10px;margin-bottom:8px}
        .row .u{flex:1;font-size:12.5px;color:#c3ccd8;word-break:break-all;line-height:1.5}
        .row.on{outline:1px solid #2f7cf6}
        .tag{font-size:11px;color:#4ade80;margin-left:4px}
        .hint{color:#6b7280;font-size:12px;line-height:1.6;margin-top:8px}
        .status{background:#101216;border-radius:8px;padding:10px 12px;font-size:12px;color:#9aa3b0;margin-bottom:10px;white-space:pre-wrap;line-height:1.6}
        #toast{position:fixed;left:50%;bottom:28px;transform:translateX(-50%);background:#1f5cc8;color:#fff;padding:10px 18px;border-radius:20px;font-size:13px;opacity:0;transition:opacity .3s;pointer-events:none;z-index:9}
        </style></head><body>
        <h1>栖木IPTV · 后台管理器</h1>
        <div class="sub">端口 1919 · 手机与机顶盒需在同一局域网。所有操作立即生效。</div>

        <div class="card">
          <h2>当前状态</h2>
          <div class="status" id="state">加载中…</div>
        </div>

        <div class="card">
          <h2>订阅源</h2>
          <div id="list"></div>
          <label>新增订阅源</label>
          <input type="text" id="newUrl" placeholder="https://example.com/list.m3u">
          <button class="gray full" onclick="add()">添加</button>
        </div>

        <div class="card">
          <h2>批量编辑</h2>
          <label>订阅源（每行一个）</label>
          <textarea id="sources" placeholder="https://example.com/list.m3u"></textarea>
          <label>节目指南 EPG（每行一个，可选）</label>
          <textarea id="epg" style="min-height:64px" placeholder="https://example.com/epg.xml"></textarea>
          <button class="full" onclick="save()">保存</button>
          <div class="hint">支持 .m3u / .m3u8 / .txt 播放列表地址，可同时配置多个源。</div>
        </div>

        <div class="card">
          <h2>直接播放</h2>
          <input type="text" id="direct" placeholder="http://example.com/live.m3u8">
          <button class="full" onclick="play()">立即播放</button>
        </div>

        <div id="toast"></div>
        <script>
        var K='$token';
        function toast(m){var t=document.getElementById('toast');t.textContent=m;t.style.opacity=1;clearTimeout(window._tt);window._tt=setTimeout(()=>t.style.opacity=0,2600);}
        function q(path){return path+(path.indexOf('?')<0?'?':'&')+'k='+K;}
        function post(path,data){
          var fd=new FormData(); Object.keys(data||{}).forEach(k=>fd.append(k,data[k]));
          return fetch(q(path),{method:'POST',body:fd}).then(r=>r.json());
        }
        function esc(s){return (s||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}
        function loadState(){
          fetch(q('/api/state')).then(r=>r.json()).then(d=>{
            var src=d.sources||[];
            var txt='订阅源：'+src.length+' 个'+(src.length?'（当前第 '+(d.active+1)+' 个）':'');
            txt+='\n节目指南：'+ (d.epgCount>0 ? (d.epgCount+' 条节目已加载') : '未加载');
            document.getElementById('state').textContent=txt;
            document.getElementById('sources').value=src.join('\n');
            document.getElementById('epg').value=(d.epg||'');
            var box=document.getElementById('list');
            if(!src.length){box.innerHTML='<div class="hint">还没有订阅源，先在下面添加一个。</div>';return;}
            box.innerHTML=src.map(function(s,i){
              var on=(i===d.active);
              return '<div class="row'+(on?' on':'')+'"><div class="u">'+esc(s)+(on?'<span class="tag">使用中</span>':'')+'</div>'+
                '<button class="gray" '+(on?'disabled':'')+' onclick="useSrc('+i+')">使用</button>'+
                '<button class="danger" onclick="delSrc('+i+')">删除</button></div>';
            }).join('');
          }).catch(()=>{document.getElementById('state').textContent='状态获取失败';});
        }
        function useSrc(i){ post('/api/switch',{i:i}).then(r=>{toast(r.msg);setTimeout(loadState,600);}).catch(()=>toast('切换失败')); }
        function delSrc(i){ if(!confirm('确定删除这个订阅源？')) return;
          post('/api/delete',{i:i}).then(r=>{toast(r.msg);setTimeout(loadState,600);}).catch(()=>toast('删除失败')); }
        function add(){ var u=document.getElementById('newUrl').value.trim(); if(!u){toast('请填写地址');return;}
          post('/api/add',{url:u}).then(r=>{toast(r.msg);document.getElementById('newUrl').value='';setTimeout(loadState,600);}).catch(()=>toast('添加失败')); }
        function save(){ var fd=new FormData();
          fd.append('sources',document.getElementById('sources').value);
          fd.append('epg',document.getElementById('epg').value);
          fetch(q('/api/save'),{method:'POST',body:fd}).then(r=>r.json()).then(r=>{toast(r.msg);setTimeout(loadState,900);}).catch(()=>toast('保存失败')); }
        function play(){ var fd=new FormData(); fd.append('url',document.getElementById('direct').value);
          fetch(q('/api/play'),{method:'POST',body:fd}).then(r=>r.json()).then(r=>toast(r.msg)).catch(()=>toast('请求失败')); }
        loadState();
        </script>
        </body></html>
    """.trimIndent()
}
