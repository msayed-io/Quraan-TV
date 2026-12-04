package com.example.player

import android.content.Context
import android.util.Log
import com.example.data.ArtworkExtractor
import com.example.data.AudioTrack
import com.example.data.QuranMediaSaver
import com.example.data.SavedAudioResult
import com.example.viewmodel.QuranPlayerUiState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class LocalHttpServer(
    private val port: Int = 8080,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrev: () -> Unit,
    private val onSearch: (String) -> Unit,
    private val onPlayTrack: (String) -> Unit,
    private val onToggleFavorite: (String) -> Unit,
    private val onToggleNightMode: () -> Unit,
    private val onSetSleepTimer: (Int?) -> Unit,
    private val onToggleShuffle: () -> Unit,
    private val onToggleRepeat: () -> Unit,
    private val onSetVolume: (Int) -> Unit = {},
    private val onAdjustVolume: (Int) -> Unit = {},
    private val onToggleMute: () -> Unit = {},
    private val appContext: Context? = null,
    private val cacheDir: File? = null,
    private val onPlayCustomAudio: (SavedAudioResult, Boolean) -> Unit = { _, _ -> },
    private val onSyncTime: (Long, String?) -> Unit = { _, _ -> },
    private val onSeekMs: (Long) -> Unit = {},
    private val onRenameTrack: (String, String, String?) -> Pair<Boolean, String> = { _, _, _ -> Pair(false, "") },
    private val onDeleteTrack: (String) -> Pair<Boolean, String> = { Pair(false, "") },
    private val getCurrentState: () -> QuranPlayerUiState
) {
    private var serverSocket: ServerSocket? = null
    private val isRunning = AtomicBoolean(false)
    private var serverExecutor: ExecutorService? = null
    private var clientWorkers: ExecutorService? = null

    companion object {
        private const val TAG = "LocalHttpServer"

        internal fun parseTimerMinutesParam(rawValue: String?): Int? {
            val trimmed = rawValue?.trim() ?: return null
            return when {
                trimmed.isEmpty() || trimmed == "null" || trimmed == "off" || trimmed == "0" -> null
                trimmed == "end" || trimmed == "-1" -> -1
                else -> trimmed.toIntOrNull()?.takeIf { it > 0 }
            }
        }

        /**
         * Returns the local IPv4 address of the device on the Wi-Fi/Ethernet network.
         */
        fun getLocalIpAddress(): String? {
            try {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                for (networkInterface in interfaces) {
                    val addresses = Collections.list(networkInterface.inetAddresses)
                    for (address in addresses) {
                        if (!address.isLoopbackAddress) {
                            val sAddr = address.hostAddress
                            val isIPv4 = sAddr.indexOf(':') < 0
                            if (isIPv4) {
                                return sAddr
                            }
                        }
                    }
                }
            } catch (ex: Exception) {
                Log.e(TAG, "Failed to get local IP address", ex)
            }
            return null
        }

        // Exact phone remote design from quran-tv-remote.html wired to real TV endpoints
        internal val HTML_REMOTE_PAGE: String = """
<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="color-scheme" content="dark">
<title>تلفاز القرآن الكريم</title>
<style>
/* الخطوط: محلية بالكامل. لتضمين خط بعينه ضع ملف woff2 بجوار الصفحة وأضف src:url() في @font-face أدناه */
@font-face{font-family:"QTV";src:local("SF Arabic"),local("IBM Plex Sans Arabic"),local("Noto Sans Arabic"),local("Cairo"),local("Tajawal"),local("Segoe UI");font-display:swap}
:root{color-scheme:dark;--bg:#050506;--card:#1c1c1e;--card2:#2c2c2e;--tx:#fff;--tx2:rgba(235,235,245,.6);--ac:#0a84ff;--ok:#30d158;--bad:#ff453a;--solid:#2c2c2e;--tint:#0a84ff;--on-accent:#fff;--drop:rgba(0,0,0,.4);--rim:1}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html{background:var(--bg)}
body{margin:0;min-height:100vh;background:var(--bg);color:var(--tx);font:500 16px/1.5 QTV,"SF Arabic","Noto Sans Arabic","Segoe UI",system-ui,sans-serif;-webkit-font-smoothing:antialiased}
button,input{font:inherit;color:inherit}
svg.i{width:22px;height:22px;flex:none;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
svg.f{fill:currentColor;stroke:none}
:focus-visible{outline:2px solid var(--ac);outline-offset:3px}

/* مادة الزجاج: كل الكبسولات والدوائر. الحافة اللامعة تُرسم بالـcanvas فقط */
.glass{position:relative;display:inline-flex;align-items:center;justify-content:center;gap:8px;border:0;padding:0;background:rgba(120,120,128,.26);-webkit-backdrop-filter:blur(24px) saturate(1.8);backdrop-filter:blur(24px) saturate(1.8);box-shadow:0 1px 3px var(--drop);cursor:pointer;transition:transform .3s cubic-bezier(.3,1.4,.5,1),background .2s,color .2s}
.glass:active{transform:scale(.93)}
.cap{height:44px;padding:0 16px;border-radius:22px;font-weight:600;font-size:15px}
.circle{width:44px;height:44px;border-radius:50%}
.circle.sm{width:36px;height:36px}
.glass.on{background:rgba(10,132,255,.26);color:var(--ac)}
.glass.tinted{background:var(--tint);color:var(--on-accent)}

/* الهيدر: كبسولات عائمة. التدرّج العلوي الاحترافي (Progressive Top Blur) منقول حرفيًا من progressive-top-blur.md */
/* ربط التوكنات: --bg موجود أعلاه ولم يُمس. --qf-top = نفس المسافة التي يبدأ بها شريط الكبسولات (.top). z-index الطبقة 9 أقل من 10 للكبسولات */
:root { --qf-top: calc(env(safe-area-inset-top, 0px) + 12px); }

/* No blanket background on any header. This independent non-interactive edge
 * blends continuously into the document; each mask has a different radius. */
.progressive-blur {
  position: fixed; inset-inline: 0; top: 0;
  height: calc(var(--qf-top) + 88px); z-index: 9; pointer-events: none;
  --qf-fade: to bottom;
  background: linear-gradient(var(--qf-fade), var(--bg), transparent);
}
.progressive-blur-bottom {
  top: auto; bottom: 0; height: calc(108px + env(safe-area-inset-bottom));
  --qf-fade: to top;
}
.progressive-blur i { display: none; position: absolute; inset: 0; }
@supports ((backdrop-filter: blur(2px)) or (-webkit-backdrop-filter: blur(2px))) {
  @supports ((mask-image: linear-gradient(black, transparent)) or (-webkit-mask-image: linear-gradient(black, transparent))) {
    .progressive-blur { background: none; }
    .progressive-blur i {
      display: block; --qf-blur: 6px; --qf-from: 25%; --qf-to: 100%;
      -webkit-backdrop-filter: blur(var(--qf-blur)) saturate(1.15);
      backdrop-filter: blur(var(--qf-blur)) saturate(1.15);
      -webkit-mask-image: linear-gradient(var(--qf-fade), black 0%, black var(--qf-from), transparent var(--qf-to));
      mask-image: linear-gradient(var(--qf-fade), black 0%, black var(--qf-from), transparent var(--qf-to));
    }
    /* Bound the strong pass to its nonzero mask region. Two passes avoid
       recursive multi-backdrop cost measured with five on software WebKit. */
    .progressive-blur i:nth-child(2) { height: 70%; bottom: auto; --qf-blur: 22px; --qf-from: 0%; --qf-to: 100%; }
    .progressive-blur-bottom i:nth-child(2) { top: auto; bottom: 0; }
  }
}
@media (prefers-reduced-transparency: reduce) {
  .progressive-blur { background: linear-gradient(var(--qf-fade), var(--bg) 25%, transparent); }
  .progressive-blur i { display: none; -webkit-backdrop-filter: none; backdrop-filter: none; }
}
.top{position:fixed;inset:0 0 auto;z-index:10;display:flex;justify-content:space-between;align-items:center;padding:calc(env(safe-area-inset-top,0px) + 12px) 16px 0;max-width:440px;margin:auto}
.top .cap{cursor:default}
.top .cap svg{color:var(--ac)}
.st{cursor:default}
.st i{width:9px;height:9px;border-radius:50%;background:var(--bad);box-shadow:0 0 0 3px rgba(255,69,58,.2)}
.st[data-state=on] i{background:var(--ok);box-shadow:0 0 0 3px rgba(48,209,88,.2)}

main{max-width:440px;margin:auto;padding:calc(env(safe-area-inset-top,0px) + 72px) 16px calc(env(safe-area-inset-bottom,0px) + 40px)}
.cover{position:relative;width:min(62vw,244px);aspect-ratio:1;margin:10px auto 20px;border-radius:34px;overflow:hidden;display:grid;place-items:center;background:linear-gradient(150deg,#2b2b30,#0f0f11);box-shadow:0 26px 60px rgba(0,0,0,.65)}
.cover svg{width:76px;height:76px;stroke-width:1.2;color:rgba(255,255,255,.5)}
.cover img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
.cover img[hidden]{display:none}
h1{margin:0 6px 20px;font-size:17px;line-height:1.5;font-weight:600;text-align:center;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}

.card{background:var(--card);border-radius:30px;padding:18px 18px 20px}
.seek{margin-bottom:14px}
.times{display:flex;justify-content:space-between;margin-top:2px;font-size:12px;color:var(--tx2);font-variant-numeric:tabular-nums}
.sl{position:relative;height:30px;display:flex;align-items:center;touch-action:none;cursor:pointer;flex:1}
.sl .tk{position:relative;width:100%;height:6px;border-radius:3px;background:rgba(255,255,255,.18);transition:height .25s cubic-bezier(.3,1.4,.5,1)}
.sl .fl{position:absolute;inset-block:0;right:0;width:calc(var(--p,0)*1%);border-radius:3px;background:#fff}
.sl .kn{position:absolute;top:50%;right:calc(var(--p,0)*1%);width:16px;height:16px;border-radius:50%;background:#fff;box-shadow:0 1px 5px rgba(0,0,0,.5);transform:translate(50%,-50%);transition:transform .25s cubic-bezier(.3,1.4,.5,1)}
.sl.on .tk{height:12px}.sl.on .kn{transform:translate(50%,-50%) scale(1.45)}
.sl.dim .fl,.sl.dim .kn{opacity:.4}
.tr{display:flex;align-items:center;justify-content:space-between;margin-bottom:18px}
.tr .circle{width:48px;height:48px}
.tr .play{width:74px;height:74px;border-radius:50%;border:0;background:#fff;color:#000;display:grid;place-items:center;cursor:pointer;transition:transform .3s cubic-bezier(.3,1.4,.5,1)}
.tr .play:active{transform:scale(.92)}.tr .play svg{width:30px;height:30px}
.vol{display:flex;align-items:center;gap:10px}
.vol .badge{height:30px;min-width:56px;padding:0 10px;border-radius:15px;font-size:13px;font-weight:600;cursor:default;font-variant-numeric:tabular-nums}

.tools{display:flex;gap:10px;margin:16px 0 26px}
.tools .cap{flex:1;height:52px;border-radius:26px;justify-content:center}
.tools .circle{width:52px;height:52px}
[aria-expanded=true]{background:rgba(120,120,128,.4)}

.search{width:100%;height:50px;border-radius:25px;justify-content:flex-start;padding:0 16px;cursor:text;margin-bottom:12px}
.search svg{color:var(--tx2)}
.search input{flex:1;min-width:0;border:0;outline:0;background:none;font-size:16px}
.search input::placeholder{color:var(--tx2)}
.list{background:var(--card);border-radius:30px;padding:8px}
.row{display:flex;align-items:center;gap:10px;width:100%;padding:12px 10px;border:0;border-radius:22px;background:none;text-align:start;cursor:pointer}
.row.act{background:var(--card2)}
.row .n{width:26px;text-align:center;font-size:14px;color:var(--tx2);flex:none}
.row .tx{flex:1;min-width:0}
.row b{display:block;font-size:16px;font-weight:600;line-height:1.5;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.row small{display:block;font-size:12.5px;color:var(--tx2);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.acts{display:flex;align-items:center;gap:2px;flex:none}
.star,.more{width:38px;height:38px;border:0;border-radius:50%;background:none;display:grid;place-items:center;color:var(--tx2);cursor:pointer;flex:none;transition:background .18s,transform .18s}
.more:hover,.star:hover{background:rgba(255,255,255,.08)}
.more:active,.star:active{transform:scale(.9);background:rgba(255,255,255,.14)}
.star.f{color:#ffd60a}.star.f svg{fill:currentColor}
.eq{display:flex;gap:2px;align-items:flex-end;height:14px;justify-content:center}
.eq i{width:3px;height:100%;border-radius:2px;background:var(--ok);transform-origin:bottom;animation:eq .9s ease-in-out infinite alternate}
.eq i:nth-child(2){animation-delay:-.3s}.eq i:nth-child(3){animation-delay:-.6s}
.paused .eq i{animation-play-state:paused}
@keyframes eq{from{transform:scaleY(.25)}to{transform:scaleY(1)}}
.empty{padding:28px 16px;text-align:center;color:var(--tx2);font-size:14px}

/* القائمة المنسدلة: مادة Regular كثيفة، بلا حافة لامعة */
.menu{position:fixed;z-index:50;min-width:250px;max-width:calc(100vw - 24px);padding:6px;border-radius:20px;background:rgba(38,38,40,.9);-webkit-backdrop-filter:blur(48px) saturate(1.8);backdrop-filter:blur(48px) saturate(1.8);box-shadow:0 20px 56px rgba(0,0,0,.65),0 2px 10px rgba(0,0,0,.4);opacity:0;transform:scale(.4);transition:transform .42s cubic-bezier(.2,1.25,.35,1),opacity .16s}
.menu.open{opacity:1;transform:none}
.mi{display:flex;align-items:center;gap:12px;width:100%;min-height:48px;padding:6px 12px;border:0;border-radius:14px;background:none;text-align:start;cursor:pointer}
.mi:hover,.mi:focus-visible{background:rgba(255,255,255,.1);outline:0}.mi:active{background:rgba(255,255,255,.16)}
.mi span{flex:1;display:grid}.mi b{font-weight:500;font-size:16px}.mi small{font-size:12px;color:var(--tx2)}
.mi .ck{width:18px;height:18px;color:var(--ac);stroke-width:2.4}
.mi.acc{color:var(--ac)}
.mi.bad{color:var(--bad)}
.menu hr{border:0;height:.5px;margin:6px 12px;background:rgba(255,255,255,.16)}
.mf{margin:2px 12px 6px;font-size:12px;line-height:1.6;color:var(--tx2)}

/* نوافذ التأكيد وإعادة التسمية: نفس تصميم القوائم المنسدلة تماماً */
.modal-bd{position:fixed;inset:0;z-index:80;display:grid;place-items:center;padding:20px;background:rgba(0,0,0,.56);-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px);opacity:0;transition:opacity .22s}
.modal-bd[hidden]{display:none}
.modal-bd.open{opacity:1}
.modal{width:100%;max-width:360px;padding:20px;border-radius:26px;background:rgba(38,38,40,.92);-webkit-backdrop-filter:blur(48px) saturate(1.8);backdrop-filter:blur(48px) saturate(1.8);box-shadow:0 24px 64px rgba(0,0,0,.72),0 2px 10px rgba(0,0,0,.45);transform:scale(.9);transition:transform .34s cubic-bezier(.2,1.25,.35,1)}
.modal-bd.open .modal{transform:none}
.modal h2{margin:0 0 6px;font-size:17px;font-weight:700;text-align:center}
.modal p{margin:0 0 16px;font-size:13.5px;line-height:1.55;color:var(--tx2);text-align:center}
.modal .fields{display:grid;gap:10px;margin-bottom:18px}
.modal .fld{display:grid;gap:4px}
.modal .fld span{font-size:12px;color:var(--tx2);padding-inline:4px}
.modal .fld input{width:100%;height:46px;padding:0 14px;border:1px solid rgba(255,255,255,.12);border-radius:15px;background:rgba(120,120,128,.2);font-size:15px;outline:0;transition:border-color .18s,background .18s}
.modal .fld input:focus{border-color:var(--ac);background:rgba(120,120,128,.28)}
.modal .m-acts{display:flex;gap:10px}
.modal .m-acts .cap{flex:1;height:46px;border-radius:23px;justify-content:center}
.glass.danger{background:var(--bad);color:#fff}

/* كبسولة الإشعارات العلوية المدمجة */
.toast{position:fixed;inset-inline:0;margin-inline:auto;top:calc(env(safe-area-inset-top,0px) + 12px);bottom:auto;width:max-content;max-width:min(320px,calc(100vw - 44px));height:38px;padding:0 14px;border-radius:999px;font-size:13px;font-weight:600;z-index:95;cursor:default;opacity:0;pointer-events:none;transform:translateY(-18px) scale(.92);background:rgba(38,38,40,.9);-webkit-backdrop-filter:blur(32px) saturate(1.8);backdrop-filter:blur(32px) saturate(1.8);box-shadow:0 12px 32px rgba(0,0,0,.55);transition:transform .36s cubic-bezier(.2,1.25,.35,1),opacity .2s,background .2s}
.toast.show{opacity:1;transform:none}
.toast i{width:8px;height:8px;border-radius:50%;flex:none;background:var(--ac);box-shadow:0 0 0 3px rgba(10,132,255,.22)}
.toast span{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.toast[data-kind=ok]{background:rgba(28,54,36,.92)}
.toast[data-kind=ok] i{background:var(--ok);box-shadow:0 0 0 3px rgba(48,209,88,.24)}
.toast[data-kind=bad]{background:rgba(62,28,28,.92)}
.toast[data-kind=bad] i{background:var(--bad);box-shadow:0 0 0 3px rgba(255,69,58,.24)}
.toast[data-kind=warn]{background:rgba(60,44,22,.92)}
.toast[data-kind=warn] i{background:#ff9f0a;box-shadow:0 0 0 3px rgba(255,159,10,.24)}

/* === الحافة اللامعة: القواعد الثلاث حرفيًا من المواصفة 4.3 === */
[data-qf-rim] > .qf-specular-rim{display:block;position:absolute;inset:0;width:100%;height:100%;border:0;padding:0;margin:0;border-radius:0;pointer-events:none;z-index:3;background:none;opacity:calc(clamp(0,var(--rim,1),1) * var(--qf-rim-layer,1) * var(--qf-rim-accessibility,1))}
[data-qf-rim="nested"] > .qf-specular-rim{--qf-rim-layer:.85}
@media (prefers-reduced-transparency:reduce){
 :root{--qf-rim-accessibility:.5}
 .glass[data-qf-rim]{background:var(--solid);-webkit-backdrop-filter:none;backdrop-filter:none}
 .glass.tinted[data-qf-rim]{background:var(--tint);color:var(--on-accent)}
 .menu,.modal{background:var(--solid);-webkit-backdrop-filter:none;backdrop-filter:none}
}
@media (prefers-reduced-motion:reduce){*{transition-duration:.01ms!important;animation:none!important}}
</style>
</head>
<body>
<!-- أيقونات SVG مدمجة (بلا أي اعتماد خارجي) -->
<svg width="0" height="0" style="position:absolute" aria-hidden="true"><defs>
<symbol id="i-note" viewBox="0 0 24 24"><path d="M9 18V6l10-2v12"/><circle cx="7" cy="18" r="2.2"/><circle cx="17" cy="16" r="2.2"/></symbol>
<symbol id="i-book" viewBox="0 0 24 24"><path d="M5 4.5A1.5 1.5 0 0 1 6.5 3H18v15H6.5A1.5 1.5 0 0 0 5 19.5z"/><path d="M5 19.5A1.5 1.5 0 0 0 6.5 21H18v-3M10 3v6l1.8-1.3L13.6 9V3"/></symbol>
<symbol id="i-play" viewBox="0 0 24 24"><path d="M6.8 5.5 L18.1 12 L6.8 18.5 Z" fill="currentColor" stroke="currentColor" stroke-linejoin="round" stroke-width="3"/></symbol>
<symbol id="i-pause" viewBox="0 0 24 24"><rect x="6.3" y="4" width="4.4" height="16" rx="1.7"/><rect x="13.3" y="4" width="4.4" height="16" rx="1.7"/></symbol>
<symbol id="i-prev" viewBox="0 0 24 24"><path d="M21.25 6.6 L13.45 12 L21.25 17.4 Z M10.55 6.6 L2.75 12 L10.55 17.4 Z" fill="currentColor" stroke="currentColor" stroke-linejoin="round" stroke-width="2.2"/></symbol>
<symbol id="i-next" viewBox="0 0 24 24"><path d="M2.75 6.6 L10.55 12 L2.75 17.4 Z M13.45 6.6 L21.25 12 L13.45 17.4 Z" fill="currentColor" stroke="currentColor" stroke-linejoin="round" stroke-width="2.2"/></symbol>
<symbol id="i-shuffle" viewBox="0 0 24 24"><g stroke-width="2.1"><path d="M3 17H6C9.8 17 10.2 7 14 7H20"/><path d="M3 7H6C7.254 7 8.138 8.089 8.896 9.548"/><path d="M11.104 14.452C11.862 15.911 12.746 17 14 17H20"/><path d="M17.8 4.2 20.6 7 17.8 9.8"/><path d="M17.8 14.2 20.6 17 17.8 19.8"/></g></symbol>
<symbol id="i-repeat" viewBox="0 0 24 24"><g stroke-width="2.1"><path d="M3.5 12.5V11A4 4 0 0 1 7.5 7H20.5"/><path d="M17.5 4 20.5 7 17.5 10"/><path d="M20.5 11.5V13A4 4 0 0 1 16.5 17H3.5"/><path d="M6.5 14 3.5 17 6.5 20"/></g></symbol>
<symbol id="i-moon" viewBox="0 0 24 24"><path d="M20.5 14.2A8.5 8.5 0 1 1 9.8 3.5a7 7 0 0 0 10.7 10.7z"/></symbol>
<symbol id="i-timer" viewBox="0 0 24 24"><circle cx="12" cy="13.5" r="7.5"/><path d="M12 9.5v4.3l2.6 1.6M9.5 2.5h5"/></symbol>
<symbol id="i-xc" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8.5"/><path d="M9 9l6 6M15 9l-6 6"/></symbol>
<symbol id="i-cloud" viewBox="0 0 24 24"><path d="M7 18a4.5 4.5 0 0 1-.6-8.96A6 6 0 0 1 17.9 8.3 4.9 4.9 0 0 1 17.5 18M12 20v-8M8.8 14.8l3.2-3.2 3.2 3.2"/></symbol>
<symbol id="i-save" viewBox="0 0 24 24"><path d="M12 4v10M8 10.5l4 4 4-4M5 17v1.5A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5V17"/></symbol>
<symbol id="i-temp" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8.5"/><path d="M10.2 8.8v6.4l5-3.2z"/></symbol>
<symbol id="i-files" viewBox="0 0 24 24"><path d="M3.5 7A1.5 1.5 0 0 1 5 5.5h4l2 2.5h8A1.5 1.5 0 0 1 20.5 9.5v8A1.5 1.5 0 0 1 19 19H5a1.5 1.5 0 0 1-1.5-1.5z"/></symbol>
<symbol id="i-spk" viewBox="0 0 24 24"><path d="M4 9.5v5h3.5l5 4v-13l-5 4zM16 9a4 4 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11"/></symbol>
<symbol id="i-mute" viewBox="0 0 24 24"><path d="M4 9.5v5h3.5l5 4v-13l-5 4zM16 9.5l5 5M21 9.5l-5 5"/></symbol>
<symbol id="i-search" viewBox="0 0 24 24"><circle cx="11" cy="11" r="6.5"/><path d="M16 16l4.5 4.5"/></symbol>
<symbol id="i-star" viewBox="0 0 24 24"><path d="M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9L12 16.9 6.8 19.7l1-5.9L3.5 9.7l5.9-.8z"/></symbol>
<symbol id="i-check" viewBox="0 0 24 24"><path d="M5 12.5l4.5 4.5L19 7.5"/></symbol>
<symbol id="i-ud" viewBox="0 0 24 24"><path d="M8 10l4-4 4 4M8 14l4 4 4-4"/></symbol>
<symbol id="i-more" viewBox="0 0 24 24"><circle cx="12" cy="5.5" r="1.6" fill="currentColor" stroke="none"/><circle cx="12" cy="12" r="1.6" fill="currentColor" stroke="none"/><circle cx="12" cy="18.5" r="1.6" fill="currentColor" stroke="none"/></symbol>
<symbol id="i-edit" viewBox="0 0 24 24"><path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z"/></symbol>
<symbol id="i-trash" viewBox="0 0 24 24"><path d="M3 6h18"/><path d="M8 6V4.5A1.5 1.5 0 0 1 9.5 3h5A1.5 1.5 0 0 1 16 4.5V6"/><path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6"/></symbol>
</defs></svg>

<div class="progressive-blur progressive-blur-top" aria-hidden="true"><i></i><i></i></div>
<header class="top">
  <div class="glass cap"><svg class="i"><use href="#i-note"/></svg><span>تلفاز القرآن الكريم</span></div>
  <div class="glass circle sm st" id="status" data-state="off" role="status" aria-label="غير متصل" title="غير متصل"><i></i></div>
</header>

<main>
  <div class="cover" id="coverBox"><svg class="i"><use href="#i-book"/></svg><img id="cover" alt="" hidden onload="this.hidden=false" onerror="this.hidden=true"></div>
  <h1 id="title"></h1>

  <section class="card" aria-label="التحكم في التشغيل">
    <div class="seek">
      <div class="sl" id="seek" role="slider" tabindex="0" aria-label="موضع التشغيل" aria-valuemin="0" aria-valuemax="100"><div class="tk"><div class="fl"></div><div class="kn"></div></div></div>
      <div class="times"><span id="tNow">00:23</span><span id="tAll">04:12</span></div>
    </div>
    <div class="tr">
      <button class="glass circle" id="shuffle" aria-label="تشغيل عشوائي" aria-pressed="false"><svg class="i"><use href="#i-shuffle"/></svg></button>
      <button class="glass circle" id="prev" aria-label="المقطع السابق"><svg class="i f"><use href="#i-prev"/></svg></button>
      <button class="play" id="play" aria-label="تشغيل"><svg class="i f"><use href="#i-play"/></svg></button>
      <button class="glass circle" id="next" aria-label="المقطع التالي"><svg class="i f"><use href="#i-next"/></svg></button>
      <button class="glass circle" id="repeat" aria-label="تكرار" aria-pressed="false"><svg class="i"><use href="#i-repeat"/></svg></button>
    </div>
    <div class="vol">
      <button class="glass circle sm" id="mute" aria-label="كتم الصوت" aria-pressed="false"><svg class="i"><use href="#i-spk"/></svg></button>
      <div class="sl" id="volume" role="slider" tabindex="0" aria-label="مستوى الصوت" aria-valuemin="0" aria-valuemax="100"><div class="tk"><div class="fl"></div><div class="kn"></div></div></div>
      <span class="glass cap badge" id="vPct" aria-live="polite">63%</span>
    </div>
  </section>

  <div class="tools">
    <button class="glass circle" id="night" aria-label="نمط الاستماع الليلي" aria-pressed="false" title="نمط الاستماع الليلي"><svg class="i"><use href="#i-moon"/></svg></button>
    <button class="glass cap" id="sleep" aria-haspopup="menu" aria-expanded="false" aria-label="مؤقت النوم"><svg class="i"><use href="#i-timer"/></svg><span id="sleepLbl">مؤقت النوم</span><svg class="i" style="width:16px;height:16px;opacity:.6"><use href="#i-ud"/></svg></button>
    <button class="glass cap tinted" id="send" aria-haspopup="menu" aria-expanded="false"><svg class="i"><use href="#i-cloud"/></svg><span>إرسال تلاوة</span></button>
  </div>

  <label class="glass cap search"><svg class="i"><use href="#i-search"/></svg><input id="q" type="search" placeholder="ابحث باسم السورة، القارئ…" autocomplete="off" enterkeyhint="search"></label>
  <section class="list" id="list" aria-label="قائمة السور"></section>
</main>

<input type="file" id="files" accept="audio/*,.mp3,.m4a,.aac,.wav,.ogg,.flac" multiple hidden>
<div class="glass cap toast" id="toast" role="status" aria-live="polite" data-kind="info"><i></i><span id="toastTx"></span></div>
<div class="modal-bd" id="modalBd" hidden><div class="modal" id="modal" role="dialog" aria-modal="true"></div></div>

<script>
/* ===== الحافة اللامعة (rim): نسخة JS حرفية من specular-rim.ts + rim.ts بلا أي تغيير في الثوابت ===== */
const IDENTITY=[1,0,0,1];
function multiply(a,b){return [a[0]*b[0]+a[2]*b[1],a[1]*b[0]+a[3]*b[1],a[0]*b[2]+a[2]*b[3],a[1]*b[2]+a[3]*b[3]];}
function intensity(nx,ny){const dot=-(nx+ny)/Math.SQRT2;return .06+.54*Math.max(0,dot)**6+.28*Math.max(0,-dot)**6;}
function boundary(x,y,w,h,radius){
  const r=Math.max(0,Math.min(radius,w/2,h/2));
  const px=x-w/2,py=y-h/2,qx=Math.abs(px)-(w/2-r),qy=Math.abs(py)-(h/2-r);
  const ox=Math.max(qx,0),oy=Math.max(qy,0),length=Math.hypot(ox,oy);
  const distance=Math.min(Math.max(qx,qy),0)+length-r;
  const nx=length>0?Math.sign(px)*ox/length:qx>qy?Math.sign(px):0;
  const ny=length>0?Math.sign(py)*oy/length:qx>qy?0:Math.sign(py);
  return {distance,nx,ny};
}
function sampleRim(x,y,w,h,r,m=IDENTITY,dpr=1){
  const {distance,nx,ny}=boundary(x,y,w,h,r);
  const det=m[0]*m[3]-m[1]*m[2];
  if(Math.abs(det)<1e-8)return {coverage:0,intensity:0};
  const sx=(m[3]*nx-m[1]*ny)/det,sy=(-m[2]*nx+m[0]*ny)/det;
  const norm=Math.hypot(sx,sy);
  if(!norm)return {coverage:0,intensity:0};
  const d=distance/norm,aa=1/dpr;
  const coverage=Math.max(0,Math.min(1,.5-(Math.abs(d+.5)-.5)/aa));
  return {coverage,intensity:intensity(sx/norm,sy/norm)};
}
function rasterRim(w,h,r,m=IDENTITY,dpr=1){
  const scale=Math.max(Math.hypot(m[0],m[1]),Math.hypot(m[2],m[3]),.01);
  const pw=Math.max(1,Math.ceil(w*dpr*scale-1e-4)),ph=Math.max(1,Math.ceil(h*dpr*scale-1e-4));
  const pixels=new Uint8ClampedArray(pw*ph*4);
  const det=Math.abs(m[0]*m[3]-m[1]*m[2]);
  if(det<1e-8)return {pixels,width:pw,height:ph};
  const inverseBound=Math.hypot(...m)/det;
  const band=(1+1/dpr)*inverseBound;
  const radius=Math.max(0,Math.min(r,w/2,h/2));
  for(let row=0;row<ph;row++){
    const y=(row+.5)*h/ph,dy=Math.max(radius-y,y-(h-radius),0);
    const outer=radius-Math.sqrt(Math.max(0,(radius+band)**2-dy*dy));
    const inner=Math.max(band,radius-Math.sqrt(Math.max(0,Math.max(0,radius-band)**2-dy*dy)));
    const full=y<band||y>h-band||dy>Math.max(0,radius-band);
    const left=Math.max(0,Math.floor(outer*pw/w));
    const leftEnd=Math.min(pw,Math.ceil(inner*pw/w));
    const right=Math.max(leftEnd,Math.floor((w-inner)*pw/w));
    const rightEnd=Math.min(pw,Math.ceil((w-outer)*pw/w));
    for(let col=full?0:left;col<(full?pw:rightEnd);col++){
      if(!full&&col>=leftEnd&&col<right){col=right-1;continue;}
      const s=sampleRim((col+.5)*w/pw,y,w,h,radius,m,dpr);
      if(!s.coverage)continue;
      const at=(row*pw+col)*4;
      pixels[at]=pixels[at+1]=pixels[at+2]=255;
      pixels[at+3]=Math.round(255*s.coverage*s.intensity);
    }
  }
  return {pixels,width:pw,height:ph};
}
/* قائمة opt-in بالاسم: الكبسولات والدوائر وشارة النسبة فقط. لا بطاقات ولا قوائم ولا نصوص */
const TARGET='.glass.cap,.glass.circle';
function angle(value){const n=parseFloat(value)||0;return value.endsWith('turn')?n*2*Math.PI:value.endsWith('rad')?n:n*Math.PI/180;}
function linear(element){
  let result=IDENTITY;
  for(let node=element;node;node=node.parentElement){
    const style=getComputedStyle(node),transform=new DOMMatrix(style.transform==='none'?undefined:style.transform);
    const values=style.scale&&style.scale!=='none'?style.scale.split(/\s+/).map(Number):[1];
    const rotation=angle(style.rotate||'0'),c=Math.cos(rotation),s=Math.sin(rotation);
    const local=multiply([c,s,-s,c],multiply([values[0],0,0,values[1]??values[0]],[transform.a,transform.b,transform.c,transform.d]));
    result=multiply(local,result);
  }
  return result;
}
function observeRims(){
  const owners=new Map();let stopped=false,animationFrame=0;
  function draw(element,owner){
    if(!element.isConnected||!element.getClientRects().length)return;
    const style=getComputedStyle(element);
    const w=parseFloat(style.width)||element.offsetWidth,h=parseFloat(style.height)||element.offsetHeight;
    if(w<=0||h<=0)return;
    const radius=style.borderTopLeftRadius;
    const r=Math.min(w/2,h/2,radius.endsWith('%')?parseFloat(radius)*Math.min(w,h)/100:parseFloat(radius)||0);
    const m=linear(element),dpr=devicePixelRatio||1;
    const key=[w,h,r,dpr,...m].map(n=>n.toFixed(5)).join('|');
    if(key===owner.key)return;
    const frame=rasterRim(w,h,r,m,dpr);
    owner.canvas.width=frame.width;owner.canvas.height=frame.height;
    const context=owner.canvas.getContext('2d');
    if(!context)return;
    context.putImageData(new ImageData(frame.pixels,frame.width,frame.height),0,0);
    owner.key=key;
  }
  function refresh(){if(!stopped)owners.forEach((owner,element)=>draw(element,owner));}
  const resize=new ResizeObserver(entries=>{for(const entry of entries){const element=entry.target,owner=owners.get(element);if(owner)draw(element,owner);}});
  function discover(){
    for(const [element,owner] of owners)if(!element.isConnected||!element.matches(TARGET)){resize.unobserve(element);owner.canvas.remove();element.removeAttribute('data-qf-rim');owners.delete(element);}
    document.querySelectorAll(TARGET).forEach(element=>{
      const existing=owners.get(element);
      if(existing){if(existing.canvas.parentElement!==element)element.append(existing.canvas);return;}
      const canvas=document.createElement('canvas');canvas.className='qf-specular-rim';canvas.setAttribute('aria-hidden','true');
      element.setAttribute('data-qf-rim',element.matches('.lg-tab-lens,.lg-segmented-thumb,.seg [aria-selected=true],.mini .on')?'nested':'single');
      element.append(canvas);const owner={canvas,key:''};owners.set(element,owner);resize.observe(element);draw(element,owner);
    });
  }
  const mutation=new MutationObserver(records=>{
    if(stopped)return;
    let structural=false;const dirty=new Set();
    for(const record of records){
      const target=record.target;
      if(target instanceof HTMLCanvasElement)continue;
      if(record.type==='childList'){
        if([...record.addedNodes,...record.removedNodes].some(n=>!(n instanceof HTMLCanvasElement)))structural=true;
      }else if(target instanceof HTMLElement){
        if(record.attributeName==='class'||record.attributeName==='aria-selected')structural=true;
        for(const element of owners.keys())if(element===target||target.contains(element))dirty.add(element);
      }
    }
    if(structural)discover();
    for(const element of dirty){const owner=owners.get(element);if(owner)draw(element,owner);}
  });
  mutation.observe(document.body,{subtree:true,childList:true,attributes:true,attributeFilter:['style','class','aria-selected','hidden','dir']});
  const animated=new Set();
  function animate(){
    animationFrame=0;if(stopped)return;
    let active=false;
    for(const [element,owner] of owners){
      let moving=false;
      for(let node=element;node;node=node.parentElement){if(node.getAnimations().some(a=>a.playState==='running')){moving=true;break;}}
      if(moving||animated.has(element))draw(element,owner);
      if(moving){animated.add(element);active=true;}else animated.delete(element);
    }
    if(active)animationFrame=requestAnimationFrame(animate);
  }
  function wake(){if(!animationFrame)animationFrame=requestAnimationFrame(animate);}
  document.addEventListener('transitionrun',wake,true);document.addEventListener('animationstart',wake,true);
  for(const name of ['transitionend','transitioncancel','animationend','animationcancel'])document.addEventListener(name,refresh,true);
  addEventListener('resize',refresh);document.fonts?.ready.then(()=>{if(!stopped){discover();refresh();}});
  discover();
  return ()=>{
    stopped=true;cancelAnimationFrame(animationFrame);resize.disconnect();mutation.disconnect();
    document.removeEventListener('transitionrun',wake,true);document.removeEventListener('animationstart',wake,true);removeEventListener('resize',refresh);
    for(const name of ['transitionend','transitioncancel','animationend','animationcancel'])document.removeEventListener(name,refresh,true);
    owners.forEach((owner,element)=>{owner.canvas.remove();element.removeAttribute('data-qf-rim');});owners.clear();
  };
}

/* ===== واجهة الريموت المربوطة بمنظومة التلفاز الحقيقية ===== */
let T=[];
const S={
  play:false,
  shuf:false,
  rep:false,
  repMode:'ALL',
  vol:100,
  mute:false,
  night:false,
  sleep:'off',
  mode:(function(){try{return localStorage.getItem('qtv_cast_mode')==='temp'?'temp':'save';}catch(_){return 'save';}})(),
  pos:0,
  dur:0,
  cur:null,
  title:'',
  subtitle:'',
  free:'—',
  canSave:true
};
let activeCoverKey='',lastSeekAt=0,lastVolAt=0,lastToggleAt=0,searchTimer=0,uploading=false;

const $=s=>document.querySelector(s);
const emit=(type,value)=>document.dispatchEvent(new CustomEvent('qtv',{detail:{type,value}}));
const fmt=s=>{const n=Math.max(0,Math.floor(s||0));const h=Math.floor(n/3600),m=Math.floor((n%3600)/60),sec=n%60;return h>0?(String(h)+':'+String(m).padStart(2,'0')+':'+String(sec).padStart(2,'0')):(String(m).padStart(2,'0')+':'+String(sec).padStart(2,'0'));};
const esc=s=>String(s==null?'':s).replace(/[&<>"]/g,c=>'&#'+c.charCodeAt(0)+';');
const icon=(n,c='')=>`<svg class="i ${'$'}{c}"><use href="#i-${'$'}{n}"/></svg>`;
const setUse=(b,n)=>b.querySelector('use').setAttribute('href','#i-'+n);
let tt;function toast(m,kind='info'){const t=$('#toast'),tx=$('#toastTx');if(!t||!tx)return;t.dataset.kind=kind||'info';tx.textContent=m;t.classList.add('show');clearTimeout(tt);tt=setTimeout(()=>t.classList.remove('show'),2500);}
const shortTxt=(s,n=18)=>{const c=String(s||'').trim();return c.length<=n?c:c.slice(0,n-1).trimEnd()+'…';};
function flag(el,on){el.classList.toggle('on',!!on);el.setAttribute('aria-pressed',!!on);}
function setOnline(on){const s=$('#status');s.dataset.state=on?'on':'off';const t=on?'متصل بالتلفاز':'غير متصل';s.setAttribute('aria-label',t);s.title=t;}
function fmtBytes(b){if(!(b>0))return 'غير متاح';const gb=b/(1024*1024*1024);return gb>=1?gb.toFixed(1)+' GB':Math.max(1,Math.round(b/(1024*1024)))+' MB';}

async function cmd(action,params={}){
  try{
    const usp=new URLSearchParams({action});
    for(const [k,v] of Object.entries(params)){if(v!==undefined&&v!==null)usp.set(k,String(v));}
    const r=await fetch('/api/command?'+usp.toString(),{cache:'no-store'});
    if(!r.ok)throw new Error('HTTP '+r.status);
    setOnline(true);
    return await r.json();
  }catch(_){
    setOnline(false);
    return null;
  }
}

/* المقابض: شريط بفلسفة آبل. يتسع عند اللمس ويكبر المقبض */
function slider(el,set){
  const at=e=>{const b=el.getBoundingClientRect();return b.width>0?Math.min(1,Math.max(0,(b.right-e.clientX)/b.width)):0;};
  el.addEventListener('pointerdown',e=>{el.setPointerCapture(e.pointerId);el.classList.add('on');set(at(e),false);});
  el.addEventListener('pointermove',e=>{if(el.classList.contains('on'))set(at(e),false);});
  el.addEventListener('pointerup',e=>{if(el.classList.contains('on')){el.classList.remove('on');set(at(e),true);}});
  el.addEventListener('pointercancel',()=>el.classList.remove('on'));
  el.addEventListener('keydown',e=>{const d={ArrowLeft:.05,ArrowUp:.05,ArrowRight:-.05,ArrowDown:-.05}[e.key];if(d){e.preventDefault();set(Math.min(1,Math.max(0,+el.getAttribute('aria-valuenow')/100+d)),true);}});
}
function paint(el,v){el.style.setProperty('--p',Math.min(100,Math.max(0,(v||0)*100)));el.setAttribute('aria-valuenow',Math.round(Math.min(1,Math.max(0,v||0))*100));}
function renderSeek(){const pct=S.dur>0?Math.min(1,Math.max(0,S.pos/S.dur)):0;paint($('#seek'),pct);$('#tNow').textContent=fmt(S.pos);$('#tAll').textContent=fmt(S.dur);}
function renderVol(){paint($('#volume'),S.vol/100);$('#vPct').textContent=S.vol+'%';$('#volume').classList.toggle('dim',S.mute);setUse($('#mute'),S.mute||!S.vol?'mute':'spk');flag($('#mute'),S.mute);}
function renderPlaybackButtons(){
  setUse($('#play'),S.play?'pause':'play');
  $('#play').setAttribute('aria-label',S.play?'إيقاف مؤقت':'تشغيل');
  $('#list').classList.toggle('paused',!S.play);
  flag($('#shuffle'),S.shuf);
  flag($('#repeat'),S.rep);
  const repLabel=S.repMode==='ONE'?'تكرار السورة الحالية':S.repMode==='ALL'?'تكرار القائمة':'التكرار متوقف';
  $('#repeat').setAttribute('aria-label',repLabel);
  $('#repeat').title=repLabel;
  flag($('#night'),S.night);
}
function updateCoverForTrack(track){
  const img=$('#cover');
  const key=track?(String(track.id)+'|'+String(track.filePath||'')+'|'+String(track.sizeBytes||0)):'';
  if(key===activeCoverKey)return;
  activeCoverKey=key;
  img.hidden=true;
  if(!track){img.removeAttribute('src');return;}
  img.src='/api/artwork?id='+encodeURIComponent(track.id)+'&v='+encodeURIComponent(String(track.sizeBytes||0))+'&t='+Date.now();
}

slider($('#seek'),(v,end)=>{
  lastSeekAt=Date.now();
  S.pos=v*S.dur;
  renderSeek();
  if(end){
    const targetMs=Math.round(S.pos*1000);
    emit('seek',Math.round(S.pos));
    cmd('seek',{posMs:targetMs}).then(()=>setTimeout(pollStatus,220));
  }
});
slider($('#volume'),(v,end)=>{
  lastVolAt=Date.now();
  S.vol=Math.round(v*100);
  if(S.mute&&S.vol)S.mute=false;
  renderVol();
  if(end){
    emit('volume',S.vol);
    cmd('set_volume',{vol:S.vol});
  }
});

/* أزرار التشغيل */
$('#play').onclick=()=>{lastToggleAt=Date.now();S.play=!S.play;renderPlaybackButtons();emit(S.play?'play':'pause');cmd('play_pause').then(()=>setTimeout(pollStatus,180));};
$('#prev').onclick=()=>{emit('prev');cmd('prev').then(()=>setTimeout(pollStatus,220));};
$('#next').onclick=()=>{emit('next');cmd('next').then(()=>setTimeout(pollStatus,220));};
$('#shuffle').onclick=()=>{lastToggleAt=Date.now();S.shuf=!S.shuf;renderPlaybackButtons();emit('shuffle',S.shuf);cmd('toggle_shuffle').then(()=>setTimeout(pollStatus,180));};
$('#repeat').onclick=async()=>{
  lastToggleAt=Date.now();
  const res=await cmd('toggle_repeat');
  if(res&&res.repeatMode){
    S.repMode=res.repeatMode;
    S.rep=S.repMode!=='OFF';
  }else{
    S.rep=!S.rep;
    S.repMode=S.rep?'ALL':'OFF';
  }
  renderPlaybackButtons();
  emit('repeat',S.rep);
  toast(S.repMode==='ONE'?'تكرار السورة الحالية':S.repMode==='ALL'?'تكرار القائمة':'تم إيقاف التكرار','info');
};
$('#mute').onclick=()=>{lastVolAt=Date.now();S.mute=!S.mute;if(!S.mute&&S.vol===0)S.vol=70;renderVol();emit('mute',S.mute);cmd('toggle_mute').then(()=>setTimeout(pollStatus,180));};
$('#night').onclick=()=>{lastToggleAt=Date.now();S.night=!S.night;renderPlaybackButtons();toast(S.night?'تفعيل الوضع الليلي':'إيقاف الوضع الليلي','info');emit('night',S.night);cmd('toggle_night').then(()=>setTimeout(pollStatus,180));};

/* القوائم المنسدلة الفعلية: تنبثق من نقطة الزر بحركة نابضة */
let M=null;
function closeMenu(){if(!M)return;const m=M;M=null;m.el.classList.remove('open');m.btn.setAttribute('aria-expanded','false');setTimeout(()=>m.el.remove(),200);}
function menu(btn,items,foot,pick){
  if(M){const same=M.btn===btn;closeMenu();if(same)return;}
  const el=document.createElement('div');el.className='menu';el.setAttribute('role','menu');
  el.innerHTML=items.map(x=>x.sep?'<hr>':`<button class="mi${'$'}{x.acc?' acc':''}${'$'}{x.bad?' bad':''}" data-v="${'$'}{x.v}" role="${'$'}{x.c===undefined?'menuitem':'menuitemradio'}"${'$'}{x.c===undefined?'':` aria-checked="${'$'}{!!x.c}"`}>${'$'}{icon(x.i)}<span><b>${'$'}{x.t}</b>${'$'}{x.s?`<small>${'$'}{x.s}</small>`:''}</span>${'$'}{x.c?icon('check','ck'):''}</button>`).join('')+(foot?`<p class="mf">${'$'}{foot}</p>`:'');
  document.body.append(el);
  const r=btn.getBoundingClientRect(),w=el.offsetWidth,h=el.offsetHeight,vw=innerWidth,vh=innerHeight;
  const left=Math.min(Math.max(12,r.right-w),vw-w-12);
  const up=r.bottom+8+h>vh-12&&r.top-8-h>12;
  el.style.left=left+'px';el.style.top=(up?r.top-8-h:r.bottom+8)+'px';
  el.style.transformOrigin=`${'$'}{r.left+r.width/2-left}px ${'$'}{up?h:0}px`;
  btn.setAttribute('aria-expanded','true');M={el,btn};
  requestAnimationFrame(()=>el.classList.add('open'));
  el.querySelector('.mi[aria-checked=true],.mi')?.focus({preventScroll:true});
  el.addEventListener('click',e=>{const b=e.target.closest('.mi');if(!b)return;closeMenu();pick(b.dataset.v);});
}
addEventListener('pointerdown',e=>{if(M&&!M.el.contains(e.target)&&!M.btn.contains(e.target))closeMenu();},true);
addEventListener('keydown',e=>{
  if(e.key==='Escape'&&!$('#modalBd').hidden){closeModal();return;}
  if(e.key==='Escape'&&M){const b=M.btn;closeMenu();b.focus();}
  else if(M&&(e.key==='ArrowDown'||e.key==='ArrowUp')){e.preventDefault();const L=[...M.el.querySelectorAll('.mi')],i=L.indexOf(document.activeElement);L[(i+(e.key==='ArrowDown'?1:-1)+L.length)%L.length].focus();}
});
addEventListener('resize',closeMenu);addEventListener('scroll',closeMenu,{passive:true});

/* مؤقت النوم: قائمة اختيار منبثقة (Pop-Up) تعرض القيمة الحالية على الزر */
const SL={off:['إيقاف المؤقت','مؤقت النوم'],end:['عند نهاية السورة الحالية','نهاية السورة'],15:['بعد 15 دقيقة','15 د'],30:['بعد 30 دقيقة','30 د'],45:['بعد 45 دقيقة','45 د'],60:['بعد ساعة','ساعة']};
function renderSleep(remainingSec){
  if(S.sleep==='off'){
    $('#sleepLbl').textContent=SL.off[1];
    $('#sleep').classList.remove('on');
  }else if(S.sleep==='end'){
    $('#sleepLbl').textContent=SL.end[1];
    $('#sleep').classList.add('on');
  }else if(remainingSec>0){
    const minsLeft=Math.max(1,Math.ceil(remainingSec/60));
    $('#sleepLbl').textContent=minsLeft+' د';
    $('#sleep').classList.add('on');
  }else{
    $('#sleepLbl').textContent=(SL[S.sleep]?SL[S.sleep][1]:(S.sleep+' د'));
    $('#sleep').classList.add('on');
  }
}
$('#sleep').onclick=e=>menu(e.currentTarget,[
  {v:'off',t:SL.off[0],i:'xc',c:S.sleep==='off'},{sep:1},
  {v:'end',t:SL.end[0],i:'timer',c:S.sleep==='end'},{sep:1},
  ...['15','30','45','60'].map(k=>({v:k,t:SL[k][0],i:'timer',c:S.sleep===k}))],'',v=>{
  lastToggleAt=Date.now();
  S.sleep=v;
  renderSleep(v==='off'||v==='end'?0:+v*60);
  toast(v==='off'?'تم إيقاف مؤقت النوم':(v==='end'?'الإيقاف بنهاية السورة':'المؤقت: '+SL[v][1]),'info');
  emit('sleep',v==='off'?0:(v==='end'?-1:+v));
  cmd('set_timer',{mins:v==='off'?'null':v}).then(()=>setTimeout(pollStatus,200));
});

/* إرسال الصوتيات: وضع الحفظ + اختيار الملفات */
$('#send').onclick=e=>menu(e.currentTarget,[
  {v:'save',t:'تشغيل + حفظ',s:S.canSave?'Download/Quran TV':'يتطلب إذن التخزين على التلفاز',i:'save',c:S.mode==='save'},
  {v:'temp',t:'تشغيل مؤقت فقط',s:'بدون حفظ على التلفاز',i:'temp',c:S.mode==='temp'},{sep:1},
  {v:'files',t:'اختيار ملفات…',i:'files',acc:1}],
  `المتاح: <bdi>${'$'}{esc(S.free)}</bdi>. يُحفظ بنفس الاسم والغلاف.`,v=>{
  if(v==='files'){$('#files').click();return;}
  S.mode=v;
  try{localStorage.setItem('qtv_cast_mode',v);}catch(_){}
  toast(v==='save'?'الحفظ في Download/Quran TV':'تشغيل مؤقت دون حفظ','info');
  emit('upload-mode',v);
});

function sendSingleFile(file,playNow,idx,total){
  return new Promise((resolve,reject)=>{
    const xhr=new XMLHttpRequest();
    const url='/api/cast_audio?filename='+encodeURIComponent(file.name)+'&mode='+encodeURIComponent(S.mode)+'&playNow='+(playNow?'true':'false');
    xhr.open('POST',url,true);
    xhr.setRequestHeader('Content-Type',file.type||'application/octet-stream');
    xhr.upload.onprogress=ev=>{
      if(ev.lengthComputable&&ev.total>0){
        const pct=Math.min(100,Math.round((ev.loaded/ev.total)*100));
        toast(total>1?('جاري الإرسال ('+(idx+1)+'/'+total+') '+pct+'%'):('جاري الإرسال '+pct+'%'),'info');
      }
    };
    xhr.onload=()=>{
      if(xhr.status>=200&&xhr.status<300){
        try{resolve(JSON.parse(xhr.responseText||'{}'));}catch(_){resolve({status:'success'});}
      }else{
        reject(new Error('HTTP '+xhr.status));
      }
    };
    xhr.onerror=()=>reject(new Error('network'));
    xhr.send(file);
  });
}

async function uploadFilesQueue(fileList){
  if(uploading||!fileList.length)return;
  uploading=true;
  let lastRes=null,okCount=0;
  try{
    for(let i=0;i<fileList.length;i++){
      const res=await sendSingleFile(fileList[i],i===0,i,fileList.length);
      if(res&&res.status==='success'){okCount++;lastRes=res;}
      else throw new Error((res&&res.message)||'فشل الإرسال');
    }
    if(lastRes&&lastRes.warning){
      toast(lastRes.warning,'warn');
    }else if(okCount>1){
      toast(S.mode==='save'?'تم حفظ '+okCount+' ملفات':'تم إرسال '+okCount+' ملفات','ok');
    }else if(lastRes){
      toast(lastRes.savedPermanently?('حُفظت: '+shortTxt(lastRes.savedFileName||'الملف')):'تم البث المؤقت',lastRes.savedPermanently?'ok':'info');
    }
    activeCoverKey='';
    setTimeout(()=>{pollStatus();loadTracks();},150);
    setTimeout(()=>{pollStatus();loadTracks();},650);
    setTimeout(()=>{pollStatus();loadTracks();},1500);
  }catch(_){
    toast('تعذر إرسال الملف','bad');
  }finally{
    uploading=false;
  }
}

$('#files').onchange=e=>{const f=[...e.target.files];if(f.length){emit('files',{files:f,mode:S.mode});uploadFilesQueue(f);}e.target.value='';};

/* نوافذ التأكيد وإعادة التسمية */
function closeModal(){
  const bd=$('#modalBd');
  if(!bd||bd.hidden)return;
  bd.classList.remove('open');
  setTimeout(()=>{bd.hidden=true;$('#modal').innerHTML='';},210);
}
$('#modalBd').onclick=e=>{if(e.target===$('#modalBd'))closeModal();};

function splitSurahAndReciter(track){
  let title=track.t||'';
  let rec=(track.rec&&track.rec!=='أخرى')?track.rec:'';
  if(rec&&title.startsWith(rec)){
    const stripped=title.slice(rec.length).replace(/^[\s\-–—_|.:]+/,'').trim();
    if(stripped)title=stripped;
  }
  return {title,rec};
}

function openRenameModal(track){
  const parts=splitSurahAndReciter(track);
  const bd=$('#modalBd'),m=$('#modal');
  m.innerHTML=`<h2>إعادة التسمية</h2><p>تعديل اسم السورة أو القارئ الظاهر على التلفاز</p><div class="fields"><label class="fld"><span>اسم السورة / التلاوة</span><input id="rnTitle" type="text" value="${'$'}{esc(parts.title)}" placeholder="اكتب اسم السورة" autocomplete="off"></label><label class="fld"><span>اسم القارئ (اختياري)</span><input id="rnReciter" type="text" value="${'$'}{esc(parts.rec)}" placeholder="اكتب اسم القارئ" autocomplete="off"></label></div><div class="m-acts"><button type="button" class="glass cap" id="mCancel">إلغاء</button><button type="button" class="glass cap tinted" id="mConfirm">حفظ التعديل</button></div>`;
  bd.hidden=false;
  requestAnimationFrame(()=>{bd.classList.add('open');$('#rnTitle')?.focus();});
  $('#mCancel').onclick=closeModal;
  const submit=async()=>{
    const newTitle=($('#rnTitle')?.value||'').trim();
    const newRec=($('#rnReciter')?.value||'').trim();
    if(!newTitle&&!newRec){toast('يرجى إدخال اسم صالح','warn');return;}
    const btn=$('#mConfirm');
    btn.disabled=true;
    const res=await cmd('rename_track',{id:track.id,title:newTitle,reciter:newRec});
    closeModal();
    if(res&&res.actionOk){
      const composed=(newRec&&newTitle)?(newRec+' - '+newTitle):(newTitle||newRec);
      track.t=composed;track.rec=newRec;
      if(S.cur===track.id){S.title=composed;showTrack();}
      renderList();
      toast('تم التعديل: '+shortTxt(composed),'ok');
      setTimeout(()=>{pollStatus();loadTracks();},150);
    }else{
      toast((res&&res.actionMessage)||'تعذر تعديل الاسم','bad');
    }
  };
  $('#mConfirm').onclick=submit;
  $('#rnTitle').onkeydown=e=>{if(e.key==='Enter'){e.preventDefault();submit();}};
  $('#rnReciter').onkeydown=e=>{if(e.key==='Enter'){e.preventDefault();submit();}};
}

function openDeleteModal(track){
  const bd=$('#modalBd'),m=$('#modal');
  m.innerHTML=`<h2>حذف التلاوة</h2><p>هل تريد حذف «${'$'}{esc(shortTxt(track.t,28))}» نهائيًا من التلفاز؟</p><div class="m-acts"><button type="button" class="glass cap" id="mCancel">إلغاء</button><button type="button" class="glass cap danger" id="mConfirm">حذف</button></div>`;
  bd.hidden=false;
  requestAnimationFrame(()=>{bd.classList.add('open');$('#mCancel')?.focus();});
  $('#mCancel').onclick=closeModal;
  $('#mConfirm').onclick=async()=>{
    $('#mConfirm').disabled=true;
    const res=await cmd('delete_track',{id:track.id});
    closeModal();
    if(res&&res.actionOk){
      T=T.filter(x=>x.id!==track.id);
      renderList();
      toast('تم الحذف: '+shortTxt(track.t),'bad');
      setTimeout(()=>{pollStatus();loadTracks();},150);
    }else{
      toast((res&&res.actionMessage)||'تعذر حذف الملف','bad');
    }
  };
}

/* البحث وقائمة السور */
function renderList(){
  const q=$('#q').value.trim().toLowerCase(),L=T.filter(x=>!q||(x.t+' '+x.s).toLowerCase().includes(q));
  $('#list').innerHTML=L.length?L.map((x,idx)=>`<div class="row${'$'}{x.id===S.cur?' act':''}" data-id="${'$'}{esc(x.id)}" role="button" tabindex="0"><span class="n">${'$'}{x.id===S.cur?'<span class="eq"><i></i><i></i><i></i></span>':(idx+1)}</span><span class="tx"><b>${'$'}{esc(x.t)}</b>${'$'}{x.id===S.cur&&x.s?`<small>${'$'}{esc(x.s)}</small>`:''}</span><div class="acts"><button class="star${'$'}{x.f?' f':''}" data-star="${'$'}{esc(x.id)}" aria-label="المفضلة" aria-pressed="${'$'}{!!x.f}">${'$'}{icon('star')}</button><button class="more" data-more="${'$'}{esc(x.id)}" aria-haspopup="menu" aria-expanded="false" aria-label="خيارات التلاوة">${'$'}{icon('more')}</button></div></div>`).join(''):'<p class="empty">لا توجد تلاوات مطابقة أو القائمة فارغة.</p>';
}
function showTrack(){
  const x=T.find(y=>y.id===S.cur);
  $('#title').textContent=(x&&x.t)||S.title||'لا يوجد مقطع قيد التشغيل';
}
$('#q').oninput=()=>{
  renderList();
  const q=$('#q').value;
  emit('search',q);
  clearTimeout(searchTimer);
  searchTimer=setTimeout(()=>cmd('search',{q}),180);
};
$('#list').onclick=e=>{
  const s=e.target.closest('[data-star]');
  if(s){
    const sid=s.dataset.star,x=T.find(y=>y.id===sid);
    if(!x)return;
    x.f=x.f?0:1;
    renderList();
    emit('favorite',{id:x.id,on:!!x.f});
    cmd('toggle_favorite',{path:x.path||x.id,id:x.id});
    toast(x.f?'أُضيفت للمفضلة':'أُزيلت من المفضلة','info');
    return;
  }
  const mBtn=e.target.closest('[data-more]');
  if(mBtn){
    e.stopPropagation();
    const mid=mBtn.dataset.more,x=T.find(y=>y.id===mid);
    if(!x)return;
    menu(mBtn,[
      {v:'rename',t:'إعادة التسمية',i:'edit'},
      {sep:1},
      {v:'delete',t:'حذف التلاوة',i:'trash',bad:1}
    ],'',v=>{
      if(v==='rename')openRenameModal(x);
      else if(v==='delete')openDeleteModal(x);
    });
    return;
  }
  const r=e.target.closest('.row');
  if(r){
    const id=r.dataset.id,x=T.find(y=>y.id===id);
    S.cur=id;
    if(x){S.title=x.t;S.subtitle=x.s;updateCoverForTrack({id:x.id,filePath:x.path,sizeBytes:x.sizeBytes});}
    showTrack();
    renderList();
    emit('select',id);
    cmd('play_track',{id}).then(()=>setTimeout(pollStatus,220));
  }
};
$('#list').onkeydown=e=>{if((e.key==='Enter'||e.key===' ')&&e.target.classList.contains('row')){e.preventDefault();e.target.click();}};

async function pollStatus(){
  try{
    const r=await fetch('/api/status',{cache:'no-store'});
    if(!r.ok)throw new Error('HTTP '+r.status);
    const d=await r.json();
    setOnline(true);
    const now=Date.now();
    const tr=d.currentTrack||null;
    S.cur=tr?tr.id:null;
    S.title=tr?(tr.title||tr.surahNameArabic||''):'';
    S.subtitle=tr?(tr.reciterOrSubtitle||tr.reciterName||''):'';
    S.canSave=d.canSaveToDownloads!==false;
    S.free=fmtBytes(d.availableSpaceBytes);
    if(now-lastToggleAt>800){
      S.play=!!d.isPlaying;
      S.shuf=!!d.isShuffle;
      S.repMode=d.repeatMode||'OFF';
      S.rep=S.repMode!=='OFF';
      S.night=!!d.isNightMode;
      const sm=d.sleepTimerMinutes;
      S.sleep=d.sleepUntilEndOfTrack?'end':((sm&&sm>0)?String(sm):'off');
      renderPlaybackButtons();
      renderSleep(d.sleepTimerRemainingSeconds||0);
    }
    if(now-lastSeekAt>900&&!$('#seek').classList.contains('on')){
      S.dur=(d.durationMs||0)/1000;
      S.pos=(d.currentPositionMs||0)/1000;
      renderSeek();
    }
    if(now-lastVolAt>900&&!$('#volume').classList.contains('on')){
      if(typeof d.volumePercent==='number')S.vol=d.volumePercent;
      S.mute=!!d.isMuted;
      renderVol();
    }
    updateCoverForTrack(tr);
    showTrack();
    renderList();
  }catch(_){
    setOnline(false);
  }
}

async function loadTracks(){
  try{
    const r=await fetch('/api/tracks',{cache:'no-store'});
    if(!r.ok)return;
    const arr=await r.json();
    if(!Array.isArray(arr))return;
    T=arr.map(x=>({
      id:String(x.id||''),
      t:x.title||x.surahNameArabic||x.fileName||'تلاوة',
      s:x.reciterOrSubtitle||x.reciterName||'',
      rec:x.reciterName||'',
      path:x.filePath||'',
      sizeBytes:x.sizeBytes||0,
      f:x.isFavorite?1:0
    }));
    showTrack();
    renderList();
  }catch(_){}
}

function syncPhoneTimeToTv(){
  try{
    const tz=Intl.DateTimeFormat().resolvedOptions().timeZone||'';
    fetch('/api/sync_time?epochMs='+Date.now()+'&tz='+encodeURIComponent(tz),{cache:'no-store'}).catch(()=>{});
  }catch(_){}
}

/* واجهة المزامنة */
window.QTV={
  status:on=>setOnline(!!on),
  cover:src=>{const img=$('#cover');if(src){img.hidden=true;img.src=src;}else{img.hidden=true;img.removeAttribute('src');}},
  progress:(pos,dur)=>{S.pos=pos||0;S.dur=dur||S.dur;renderSeek();},
  volume:(v,muted)=>{S.vol=v;S.mute=!!muted;renderVol();},
  free:t=>{S.free=t;}
};

renderSeek();renderVol();renderPlaybackButtons();renderSleep(0);showTrack();renderList();
observeRims();
syncPhoneTimeToTv();
setInterval(syncPhoneTimeToTv,60000);
setInterval(pollStatus,1000);
setInterval(loadTracks,3000);
pollStatus();
loadTracks();
</script>
</body>
</html>
        """.trimIndent()
    }

    fun start() {
        if (isRunning.getAndSet(true)) {
            return
        }

        serverExecutor = Executors.newSingleThreadExecutor()
        clientWorkers = Executors.newCachedThreadPool()

        serverExecutor?.execute {
            try {
                serverSocket = ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"))
                Log.i(TAG, "Local HTTP Server started successfully on port $port")

                while (isRunning.get()) {
                    try {
                        val clientSocket = serverSocket?.accept() ?: break
                        clientWorkers?.execute {
                            handleClientSocket(clientSocket)
                        }
                    } catch (se: SocketException) {
                        if (!isRunning.get()) {
                            break
                        }
                        Log.w(TAG, "SocketException in server accept loop: ${se.message}")
                    } catch (e: Exception) {
                        if (isRunning.get()) {
                            Log.e(TAG, "Exception in server accept loop", e)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to bind local HTTP server on port $port", e)
            }
        }
    }

    fun stop() {
        isRunning.set(false)
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to close server socket", e)
        }
        serverSocket = null

        try {
            clientWorkers?.shutdownNow()
            serverExecutor?.shutdownNow()
            Log.i(TAG, "Local HTTP Server stopped successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop executors", e)
        }
    }

    private fun handleClientSocket(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 180000 // Support large Quran surah uploads without premature timeout
                val rawIn = s.getInputStream()

                // Read headers safely byte by byte until \r\n\r\n
                val headersBuffer = ByteArrayOutputStream()
                var prevByte = -1
                var prevPrevByte = -1
                var prevPrevPrevByte = -1

                while (true) {
                    val b = rawIn.read()
                    if (b == -1) break
                    headersBuffer.write(b)
                    if (prevPrevPrevByte == '\r'.code && prevPrevByte == '\n'.code && prevByte == '\r'.code && b == '\n'.code) {
                        break
                    }
                    prevPrevPrevByte = prevPrevByte
                    prevPrevByte = prevByte
                    prevByte = b
                }

                val headersText = headersBuffer.toString("UTF-8")
                val headerLines = headersText.split("\r\n")
                if (headerLines.isEmpty() || headerLines[0].isBlank()) return

                val requestLine = headerLines[0]
                val parts = requestLine.split(" ")
                if (parts.size < 2) return

                val method = parts[0].uppercase()
                val fullUri = parts[1]

                // Parse headers map
                val headersMap = mutableMapOf<String, String>()
                for (i in 1 until headerLines.size) {
                    val line = headerLines[i]
                    val colonIdx = line.indexOf(':')
                    if (colonIdx > 0) {
                        val key = line.substring(0, colonIdx).trim().lowercase()
                        val value = line.substring(colonIdx + 1).trim()
                        headersMap[key] = value
                    }
                }

                val uriParts = fullUri.split("?", limit = 2)
                val path = uriParts[0]
                val query = if (uriParts.size > 1) uriParts[1] else ""

                val os = s.getOutputStream()

                if (method == "OPTIONS") {
                    sendResponse(os, 200, "OK", "text/plain", ByteArray(0))
                    return
                }

                when (path) {
                    "/", "/index.html" -> {
                        val bytes = HTML_REMOTE_PAGE.toByteArray(Charsets.UTF_8)
                        sendResponse(os, 200, "OK", "text/html; charset=utf-8", bytes)
                    }
                    "/api/status" -> {
                        val responseJson = generateStatusJson()
                        val bytes = responseJson.toByteArray(Charsets.UTF_8)
                        sendResponse(os, 200, "OK", "application/json; charset=utf-8", bytes)
                    }
                    "/api/tracks" -> {
                        val responseJson = generateTracksJson()
                        val bytes = responseJson.toByteArray(Charsets.UTF_8)
                        sendResponse(os, 200, "OK", "application/json; charset=utf-8", bytes)
                    }
                    "/api/artwork" -> {
                        val params = parseQueryParams(query)
                        val requestedId = params["id"]
                        val requestedPath = params["path"]
                        val state = getCurrentState()
                        val targetTrack = when {
                            !requestedId.isNullOrBlank() ->
                                state.tracks.find { it.id == requestedId }
                                    ?: state.currentTrack?.takeIf { it.id == requestedId }
                            !requestedPath.isNullOrBlank() ->
                                state.tracks.find { it.filePath == requestedPath }
                                    ?: state.currentTrack?.takeIf { it.filePath == requestedPath }
                            else -> state.currentTrack
                        }
                        val raw = targetTrack?.let {
                            ArtworkExtractor.getRawArtworkBytes(appContext, it.filePath, it.uri)
                        }
                        if (raw != null && raw.bytes.isNotEmpty()) {
                            sendResponse(os, 200, "OK", raw.mimeType, raw.bytes)
                        } else {
                            sendResponse(os, 404, "Not Found", "text/plain", ByteArray(0))
                        }
                    }
                    "/api/command" -> {
                        val responseJson = handleCommand(query)
                        val bytes = responseJson.toByteArray(Charsets.UTF_8)
                        sendResponse(os, 200, "OK", "application/json; charset=utf-8", bytes)
                    }
                    "/api/cast_audio" -> {
                        val contentLength = headersMap["content-length"]?.toLongOrNull() ?: 0L
                        val queryMap = parseQueryParams(query)
                        val originalFilename = queryMap["filename"] ?: "quran_audio_${System.currentTimeMillis()}.mp3"
                        val mode = if (queryMap["mode"] == "temp") "temp" else "save"
                        val playNow = queryMap["playNow"] != "false"
                        val responseJson = handleAudioUpload(rawIn, contentLength, originalFilename, mode, playNow)
                        val bytes = responseJson.toByteArray(Charsets.UTF_8)
                        sendResponse(os, 200, "OK", "application/json; charset=utf-8", bytes)
                    }
                    "/api/sync_time" -> {
                        val params = parseQueryParams(query)
                        val epochMs = params["epochMs"]?.toLongOrNull() ?: 0L
                        val tz = params["tz"]
                        if (epochMs > 1_577_836_800_000L) {
                            onSyncTime(epochMs, tz)
                        }
                        val bytes = """{"status":"success","action":"sync_time"}""".toByteArray(Charsets.UTF_8)
                        sendResponse(os, 200, "OK", "application/json; charset=utf-8", bytes)
                    }
                    else -> {
                        val notFoundBytes = "404 Not Found".toByteArray(Charsets.UTF_8)
                        sendResponse(os, 404, "Not Found", "text/plain", notFoundBytes)
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Client connection handled or ended: ${e.message}")
        }
    }

    private fun handleAudioUpload(
        rawIn: InputStream,
        contentLength: Long,
        originalFilename: String,
        mode: String,
        playNow: Boolean
    ): String {
        return try {
            val savePermanently = (mode == "save")
            val result = QuranMediaSaver.saveStream(
                context = appContext,
                cacheDir = cacheDir,
                rawIn = rawIn,
                contentLength = contentLength,
                originalFilename = originalFilename,
                savePermanently = savePermanently
            )

            Log.i(
                TAG,
                "Received audio file '${result.displayFileName}' (savedPermanently=${result.savedPermanently}, path=${result.filePath}, bytes=${result.sizeBytes})"
            )

            onPlayCustomAudio(result, playNow)

            val warningJson = if (result.warningMessage != null) "\"${escapeJson(result.warningMessage)}\"" else "null"
            """{"status":"success","action":"cast_audio","mode":"${if (result.savedPermanently) "save" else "temp"}","savedFileName":"${escapeJson(result.displayFileName)}","savedFolder":"${escapeJson(result.folderLabel)}","savedPermanently":${result.savedPermanently},"filePath":"${escapeJson(result.filePath)}","sizeBytes":${result.sizeBytes},"warning":$warningJson}"""
        } catch (e: Exception) {
            Log.e(TAG, "Error receiving casted audio", e)
            """{"status":"error","message":"${escapeJson(e.message ?: "Upload failed")}"}"""
        }
    }

    private fun sendResponse(
        os: OutputStream,
        statusCode: Int,
        statusText: String,
        contentType: String,
        body: ByteArray
    ) {
        val header = StringBuilder()
        header.append("HTTP/1.1 $statusCode $statusText\r\n")
        header.append("Content-Type: $contentType\r\n")
        header.append("Content-Length: ${body.size}\r\n")
        header.append("Cache-Control: no-store\r\n")
        header.append("Access-Control-Allow-Origin: *\r\n")
        header.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        header.append("Access-Control-Allow-Headers: *\r\n")
        header.append("Connection: close\r\n")
        header.append("\r\n")

        os.write(header.toString().toByteArray(Charsets.UTF_8))
        if (body.isNotEmpty()) {
            os.write(body)
        }
        os.flush()
    }

    private fun generateStatusJson(): String {
        val state = getCurrentState()
        val track = state.currentTrack
        val escapedTrack = if (track != null) {
            """
            {
                "id": "${escapeJson(track.id)}",
                "title": "${escapeJson(track.title)}",
                "surahNameArabic": "${escapeJson(track.surahNameArabic)}",
                "reciterOrSubtitle": "${escapeJson(track.reciterOrSubtitle)}",
                "fileName": "${escapeJson(track.fileName)}",
                "filePath": "${escapeJson(track.filePath)}",
                "durationMs": ${track.durationMs},
                "sizeBytes": ${track.sizeBytes},
                "reciterName": "${escapeJson(track.reciterName)}"
            }
            """.trimIndent()
        } else {
            "null"
        }

        val canSave = appContext?.let { QuranMediaSaver.hasWritePermissionForDownloads(it) } ?: false
        val freeBytes = appContext?.let { QuranMediaSaver.getAvailableDownloadSpaceBytes(it) } ?: -1L

        return """
        {
            "isPlaying": ${state.isPlaying},
            "isBuffering": ${state.isBuffering},
            "currentPositionMs": ${state.currentPositionMs},
            "durationMs": ${state.durationMs},
            "progress": ${state.progress},
            "repeatMode": "${state.repeatMode.name}",
            "isShuffle": ${state.isShuffle},
            "isNightMode": ${state.isNightMode},
            "sleepTimerMinutes": ${state.sleepTimerMinutes ?: "null"},
            "sleepTimerRemainingSeconds": ${state.sleepTimerRemainingSeconds},
            "sleepUntilEndOfTrack": ${state.sleepUntilEndOfTrack},
            "isScreensaverActive": ${state.isScreensaverActive},
            "volumePercent": ${state.volumePercent},
            "isMuted": ${state.isMuted},
            "canSaveToDownloads": $canSave,
            "availableSpaceBytes": $freeBytes,
            "currentTrack": $escapedTrack
        }
        """.trimIndent()
    }

    private fun generateTracksJson(): String {
        val state = getCurrentState()
        val tracksList = state.tracks
        val jsonArray = tracksList.joinToString(separator = ",") { track ->
            val isFav = state.favorites.contains(track.filePath)
            """
            {
                "id": "${escapeJson(track.id)}",
                "title": "${escapeJson(track.title)}",
                "surahNameArabic": "${escapeJson(track.surahNameArabic)}",
                "reciterOrSubtitle": "${escapeJson(track.reciterOrSubtitle)}",
                "fileName": "${escapeJson(track.fileName)}",
                "filePath": "${escapeJson(track.filePath)}",
                "durationMs": ${track.durationMs},
                "sizeBytes": ${track.sizeBytes},
                "reciterName": "${escapeJson(track.reciterName)}",
                "isFavorite": $isFav
            }
            """.trimIndent()
        }
        return "[$jsonArray]"
    }

    private fun handleCommand(query: String): String {
        val params = parseQueryParams(query)
        val action = params["action"] ?: ""

        Log.i(TAG, "Command received from phone: action=$action")

        var actionOk = true
        var actionMessage = ""

        when (action) {
            "play_pause" -> onPlayPause()
            "play" -> {
                val state = getCurrentState()
                if (!state.isPlaying) onPlayPause()
            }
            "pause" -> {
                val state = getCurrentState()
                if (state.isPlaying) onPlayPause()
            }
            "next" -> onNext()
            "prev" -> onPrev()
            "search" -> {
                val q = params["q"] ?: ""
                onSearch(q)
            }
            "play_track" -> {
                val id = params["id"] ?: ""
                onPlayTrack(id)
            }
            "toggle_favorite" -> {
                val target = params["path"] ?: params["id"] ?: ""
                onToggleFavorite(target)
            }
            "toggle_night" -> onToggleNightMode()
            "toggle_shuffle" -> onToggleShuffle()
            "toggle_repeat" -> onToggleRepeat()
            "set_timer" -> {
                val mins = parseTimerMinutesParam(params["mins"])
                onSetSleepTimer(mins)
            }
            "set_volume" -> {
                val vol = params["vol"]?.toIntOrNull() ?: 100
                onSetVolume(vol)
            }
            "adjust_volume" -> {
                val delta = params["delta"]?.toIntOrNull() ?: 0
                onAdjustVolume(delta)
            }
            "toggle_mute" -> onToggleMute()
            "seek" -> {
                val posMs = params["posMs"]?.toLongOrNull()
                    ?: params["pos"]?.toDoubleOrNull()?.let { (it * 1000.0).toLong() }
                if (posMs != null) {
                    onSeekMs(posMs)
                }
            }
            "rename_track" -> {
                val id = params["id"] ?: ""
                val title = params["title"] ?: ""
                val reciter = params["reciter"]
                val (ok, msg) = onRenameTrack(id, title, reciter)
                actionOk = ok
                actionMessage = msg
            }
            "delete_track" -> {
                val id = params["id"] ?: ""
                val (ok, msg) = onDeleteTrack(id)
                actionOk = ok
                actionMessage = msg
            }
        }

        val updated = getCurrentState()
        return """{"status":"success","action":"${escapeJson(action)}","actionOk":$actionOk,"actionMessage":"${escapeJson(actionMessage)}","repeatMode":"${updated.repeatMode.name}","isShuffle":${updated.isShuffle},"isNightMode":${updated.isNightMode},"isPlaying":${updated.isPlaying},"sleepTimerMinutes":${updated.sleepTimerMinutes ?: "null"},"sleepUntilEndOfTrack":${updated.sleepUntilEndOfTrack}}"""
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        if (query.isBlank()) return result
        val pairs = query.split("&")
        for (pair in pairs) {
            val idx = pair.indexOf("=")
            if (idx > 0) {
                val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                result[key] = value
            }
        }
        return result
    }

    private fun escapeJson(str: String): String {
        return str.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }
}
