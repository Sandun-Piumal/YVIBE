/*
 * YVIBE video downloader (runs inside a hidden YouTube page).
 * Adapted from YTPro by Prateek Chaubey (MIT licence) - https://github.com/prateek-chaubey/YTPRO
 * The format handling, PoToken (BotGuard) and SABR streaming logic come from YTPro's innertube.js.
 */

// ports that the app hands back, one per output file
const pendingStreams = {};
window.addEventListener("message", (event) => {
  if (typeof event.data === "string" && event.data.startsWith("PORT_FOR:") && event.ports.length > 0) {
    const fileName = event.data.substring(9);
    if (pendingStreams[fileName]) {
      pendingStreams[fileName](event.ports[0]);
      delete pendingStreams[fileName];
    }
  }
});
function createDedicatedPipe(fileName) {
  return new Promise((resolve) => {
    pendingStreams[fileName] = resolve;
    window.Android.requestBinaryPort(fileName);
  });
}

async function pipeToDisk(stream, fileName, expectedBytes, onProg) {
  const filePort = await createDedicatedPipe(fileName);
  const reader = stream.getReader();
  let total = 0;
  try {
    const CHUNK_SIZE = 1024 * 512;
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (value && value.length > 0) {
        let offset = 0;
        while (offset < value.length) {
          const chunkBuffer = value.slice(offset, offset + CHUNK_SIZE).buffer;
          filePort.postMessage(chunkBuffer);
          offset += chunkBuffer.byteLength;
          total += chunkBuffer.byteLength;
          onProg(total);
          await new Promise(r => setTimeout(r, 5));
        }
      }
    }
  } finally {
    filePort.postMessage("END");
  }
  return total;
}

let __yvdlResolve;
const __yvdlReady = new Promise(r => { __yvdlResolve = r; });

window.yvdlRun = async function () {
try {

var videoId = "";
if (window.location.pathname.indexOf("shorts") > -1) {
  videoId = window.location.pathname.substr(8, window.location.pathname.length);
} else {
  videoId = new URLSearchParams(window.location.search).get("v");
}
if (!videoId) { window.Android?.showToast?.('No video ID found in URL.'); return; }

const __t0 = Date.now();
const __st = (m) => { try { window.Android.dlStage(m + ' (' + Math.round((Date.now()-__t0)/1000) + 's)'); } catch(e){} };
__st('Loading libraries');
// Imports
const [yti, gv1, gv2, bg1, bg2, bg3, bg4] = await Promise.all([
  import('https://cdn.jsdelivr.net/npm/youtubei.js@18.0.0/bundle/browser.min.js'),
  import('https://esm.sh/googlevideo@4.1.1/sabr-stream'),
  import('https://esm.sh/googlevideo@4.1.1/utils'),
  import('https://esm.sh/bgutils-js@4.0.3/botguard'),
  import('https://esm.sh/bgutils-js@4.0.3/shared-types'),
  import('https://esm.sh/bgutils-js@4.0.3/utils'),
  import('https://esm.sh/bgutils-js@4.0.3/webpo')
]);
__st('Libraries loaded');
const { Innertube, Platform, Constants, IRawResponse } = yti;
const { SabrStream } = gv1;
const { buildSabrFormat, EnabledTrackTypes } = gv2;
const { BotGuardClient, getChallenge } = bg1;
const { WebPoSignalOutput } = bg2;
const { buildURL, getHeaders, USER_AGENT, parseLooseJSON } = bg3;
const { WebPoMinter } = bg4;




async function fetchFunction(input, init = {}) {


const reqUrl = input instanceof Request ? input.url : input.toString();
const url    = new URL(reqUrl);
const method = init.method ?? (input instanceof Request ? input.method : 'GET');
const headers = new Headers();

if (input instanceof Request) input.headers.forEach((v, k) => headers.set(k, v));
if (init.headers) new Headers(init.headers).forEach((v, k) => headers.set(k, v));

headers.set('User-Agent', "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
headers.set('Sec-Ch-Ua', '"Chromium";v="124", "Google Chrome";v="124", "Not-A.Brand";v="99"');
headers.set('Sec-Ch-Ua-Mobile', '?0');
headers.set('Sec-Ch-Ua-Platform', '"Windows"');

const playerId = Array.from(document.scripts)
.map(s => s.src.match(/player\/(.*?)\/player/))
.find(m => m)?.[1] || '4b0d80ee';

if (url.pathname === '/iframe_api') {
const mockedApiCode = `var scriptUrl = 'https:\\/\\/www.youtube.com\\/s\\/player\\/${playerId}\\/www-widgetapi.vflset\\/www-widgetapi.js';try{var ttPolicy=window.trustedTypes.createPolicy("youtube-widget-api",{createScriptURL:function(x){return x}});scriptUrl=ttPolicy.createScriptURL(scriptUrl)}catch(e){}var YT;if(!window["YT"])YT={loading:0,loaded:0};var YTConfig;if(!window["YTConfig"])YTConfig={"host":"https://www.youtube.com"};\nif(!YT.loading){YT.loading=1;(function(){var l=[];YT.ready=function(f){if(YT.loaded)f();else l.push(f)};window.onYTReady=function(){YT.loaded=1;var i=0;for(;i<l.length;i++)try{l[i]()}catch(e){}};YT.setConfig=function(c){var k;for(k in c)if(c.hasOwnProperty(k))YTConfig[k]=c[k]};var a=document.createElement("script");a.type="text/javascript";a.id="www-widgetapi-script";a.src=scriptUrl;a.async=true;var c=document.currentScript;if(c){var n=c.nonce||c.getAttribute("nonce");if(n)a.setAttribute("nonce",\nn)}var b=document.getElementsByTagName("script")[0];b.parentNode.insertBefore(a,b)})()};`;
return new Response(mockedApiCode, { status: 200, headers: { 'Content-Type': 'text/javascript' } });
}

if (url.pathname.startsWith('/s/player/')) {
url.hostname = 'www.youtube.com';
headers.delete('Cookie');
headers.set('Origin',  'https://www.youtube.com');
headers.set('Referer', 'https://www.youtube.com/');
} else {
if (url.hostname.includes('youtube.com')) url.hostname = 'm.youtube.com';
headers.set('Origin',  'https://m.youtube.com');
headers.set('Referer', 'https://m.youtube.com/');
if (cookies) headers.set('Cookie', cookies);
}

let body = init.body ?? null;
if (!body && input instanceof Request && method !== 'GET' && method !== 'HEAD') {
body = await input.arrayBuffer();
}
return fetch(url.toString(), { method, headers, body, credentials: 'omit' });
}



  

Platform.shim.eval = async (data, env) => {
const props = [];
if (env.n)   props.push(`n: exportedVars.nFunction("${env.n}")`);
if (env.sig) props.push(`sig: exportedVars.sigFunction("${env.sig}")`);
return new Function(`${data.output}\nreturn { ${props.join(', ')} }`)();
};

// Create Innertube (WEB Client Setup & Proxy)
const cookies = window.Android?.getAllCookies?.('https://www.youtube.com') ?? '';

__st('Starting YouTube session');
const yt = await Innertube.create({
cookie: cookies,
retrieve_player: true,
generate_session_locally: true,
fetch: fetchFunction});




  

// PoToken Generator 
let placeholderPoToken = null;

  
async function generateFullPoToken() {
try {

const initialAttestationData = document.body.innerHTML.match(/window\.ytAtN\(\s*({[\s\S]*?})\s*\)/);
const initialAttestationDataJson = parseLooseJSON(initialAttestationData[1]);


const payload = {
  engagementType: 'ENGAGEMENT_TYPE_UNBOUND',
  eacrToken: initialAttestationDataJson.T
};


const challengeResponse =  await yt.actions.execute('/att/get', { parse: true, ...payload });


const bg = challengeResponse.bg_challenge;

const challenge = {
interpreterUrl: {
privateDoNotAccessOrElseTrustedResourceUrlWrappedValue:
bg.interpreter_url.private_do_not_access_or_else_trusted_resource_url_wrapped_value,
},
interpreterHash:            bg.interpreter_hash,
program:                    bg.program,
globalName:                 bg.global_name,
clientExperimentsStateBlob: bg.client_experiments_state_blob,
};

const interpreterJsRes = await fetch(
`https:${challenge.interpreterUrl.privateDoNotAccessOrElseTrustedResourceUrlWrappedValue}`
);
const interpreterJS = await interpreterJsRes.text();

new Function(interpreterJS)();
const bgClient = await BotGuardClient.create({
program:    challenge.program,
globalName: challenge.globalName,
globalObject:  window,
});

const webPoSignalOutput = [];
const botguardResponse  = await bgClient.snapshot({ webPoSignalOutput });

const REQUEST_KEY       = 'O43z0dpjhgX20SCx4KAo';
const integrityTokenRes = await fetch(buildURL('GenerateIT'), {
method:  'POST',
headers: getHeaders(),
body:    JSON.stringify([REQUEST_KEY, botguardResponse]),
});
const [integrityToken, estimatedTtlSecs, mintRefreshThreshold, websafeFallbackToken] =
await integrityTokenRes.json();

if (!integrityToken) throw new Error('Empty integrity token');

const minter  = await WebPoMinter.create(
{ integrityToken, estimatedTtlSecs, mintRefreshThreshold, websafeFallbackToken },
webPoSignalOutput
);

return await minter.mintAsWebsafeString(videoId);
} catch (e) {
console.error('[YTPRO] PoToken generation failed:', e);
return null;
}
}

const fullTokenPromise = generateFullPoToken();   // runs in the background, only needed when the download starts

__st('Reading video info');
const info = await yt.getBasicInfo(videoId, { client: 'WEB' });
__st('Video info received');

 
const player = yt.session.player;
const streamingData = info.streaming_data;
  

if (!streamingData || !player) { 
window.Android?.showToast?.('No streaming data or player found.'); 
return; 
}

const safeTitle = info.basic_info.title.replace(/[\/\\?%*:|"<>]/g, '-');

// Fallback size formatter just in case window.formatFileSize isn't ready
const formatBytes = (bytes) => {
if (window.formatFileSize) return window.formatFileSize(bytes);
if (bytes === 0 || isNaN(bytes)) return "Unknown Size";
const k = 1024;
const sizes = ['Bytes', 'KB', 'MB', 'GB'];
const i = Math.floor(Math.log(bytes) / Math.log(k));
return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i];
};

// Helper to standardize format objects
const cleanFormat = (f) => {
const durationSec = (f.approxDurationMs || f.approx_duration_ms || info.basic_info.duration * 1000 || 0) / 1000;
const bytes = f.contentLength ? parseInt(f.contentLength) : (f.bitrate ? Math.floor((f.bitrate * durationSec) / 8) : 0);
const mime = f.mimeType || f.mime_type || "";
const isWebm = mime.includes('webm');
const isMp4 = mime.includes('mp4');
const codec = mime.match(/codecs="(.*?)"/)?.[1] || "";

return {
itag: f.itag,
mimeType: mime,
container: isWebm ? 'webm' : (isMp4 ? 'mp4' : 'other'),
codec: codec,
qualityLabel: f.qualityLabel || f.quality_label || null,
bitrate: f.bitrate,
width: f.width,
hasVideo: !!f.width,
hasAudio: !!f.audioSampleRate || !!f.audio_sample_rate || mime.startsWith('audio/'),
languageId: f.language || f.audioTrack?.id || f.audio_track?.id || 'default',
languageName: f.audioTrack?.displayName || f.audio_track?.display_name || 'Default',
isDefaultAudio: f.audioTrack?.audioIsDefault || f.audio_track?.audio_is_default || (!f.audioTrack && !f.audio_track),
sizeBytes: bytes,
audioQuality:f.audio_quality || null,
audioTrackId:f.audio_track?.id,
sizeFormatted: formatBytes(bytes)
};
};

// Extract raw lists
const rawFormats = streamingData.formats || [];
const rawAdaptive = streamingData.adaptive_formats || [];

const preMuxed = rawFormats.map(cleanFormat);
const adaptive = rawAdaptive.map(cleanFormat);

// Filter adaptive for matching
const videoOnly = adaptive.filter(f => f.hasVideo && !f.hasAudio);
const audioOnly = adaptive.filter(f => f.hasAudio && !f.hasVideo);

// ── BUILD CATEGORY 2: MUXABLE COMBINATIONS ──
const muxableOptions = [];

// Get all unique video qualities (e.g., "1080p60", "1080p", "720p")
const uniqueQualities = [...new Set(videoOnly.map(v => v.qualityLabel).filter(Boolean))]
.sort((a, b) => parseInt(b) - parseInt(a)); // Sort High to Low

// Get all unique audio languages
const uniqueLanguages = [];
const langMap = new Map();
audioOnly.forEach(a => {
if (!langMap.has(a.languageId)) {
langMap.set(a.languageId, { id: a.languageId, name: a.languageName, isDefault: a.isDefaultAudio });
uniqueLanguages.push(langMap.get(a.languageId));
}
});

// Create explicit safe pairs
uniqueQualities.forEach(quality => {
// Ban AV1 to protect Android MediaMuxer
const vForQuality = videoOnly.filter(v => v.qualityLabel === quality && !v.codec.includes('av01'));

// Sort to get highest bitrate video for the container
const mp4Video = vForQuality.filter(v => v.container === 'mp4').sort((a,b) => b.bitrate - a.bitrate)[0];
const webmVideo = vForQuality.filter(v => v.container === 'webm').sort((a,b) => b.bitrate - a.bitrate)[0];

uniqueLanguages.forEach(lang => {
const aForLang = audioOnly.filter(a => a.languageId === lang.id);

// Sort to get highest bitrate audio for the container
const mp4Audio = aForLang.filter(a => a.container === 'mp4').sort((a,b) => b.bitrate - a.bitrate)[0];
const webmAudio = aForLang.filter(a => a.container === 'webm').sort((a,b) => b.bitrate - a.bitrate)[0];

// Add matching MP4 pair
if (mp4Video && mp4Audio) {
muxableOptions.push({
type: 'muxable',
qualityLabel: quality,
language: lang.name,
languageId: lang.id,
isDefaultLanguage: lang.isDefault,
container: 'mp4',
totalBytes: mp4Video.sizeBytes + mp4Audio.sizeBytes,
totalSizeFormatted: formatBytes(mp4Video.sizeBytes + mp4Audio.sizeBytes),
videoItag: mp4Video.itag,
audioItag: mp4Audio.itag,
videoDetails: mp4Video,
audioDetails: mp4Audio
});
}

// Add matching WebM pair
if (webmVideo && webmAudio) {
muxableOptions.push({
type: 'muxable',
qualityLabel: quality,
language: lang.name,
languageId: lang.id,
isDefaultLanguage: lang.isDefault,
container: 'webm',
totalBytes: webmVideo.sizeBytes + webmAudio.sizeBytes,
totalSizeFormatted: formatBytes(webmVideo.sizeBytes + webmAudio.sizeBytes),
videoItag: webmVideo.itag,
audioItag: webmAudio.itag,
videoDetails: webmVideo,
audioDetails: webmAudio
});
}
});
});


// ---- tell the app what can be downloaded ----
if (info.basic_info.is_live || info.basic_info.is_live_content) {
  window.Android.dlError("Live streams cannot be downloaded");
  return;
}
const defLang = uniqueLanguages.find(l => l.isDefault) || uniqueLanguages[0];
const seenQ = {};
const videoOptions = [];
muxableOptions.forEach(m => {
  if (m.container !== 'mp4' || !defLang || m.languageId !== defLang.id) return;
  if (seenQ[m.qualityLabel]) return;
  seenQ[m.qualityLabel] = true;
  videoOptions.push({
    label: m.qualityLabel, size: m.totalBytes,
    videoItag: m.videoItag, audioItag: m.audioItag, langId: m.languageId
  });
});
let bestAudio = null;
audioOnly.filter(a => a.container === 'mp4' && (!defLang || a.languageId === defLang.id))
  .forEach(a => { if (!bestAudio || (a.bitrate || 0) > (bestAudio.bitrate || 0)) bestAudio = a; });
window.Android.dlFormats(JSON.stringify({
  title: info.basic_info.title,
  video: videoOptions,
  audio: bestAudio ? { size: bestAudio.sizeBytes, audioItag: bestAudio.itag, langId: bestAudio.languageId } : null
}));

// ── 7. Extract SABR URL & Config ──────────────────────────────────────────
async function extractSabrConfig(playerInfo) {
const url = await player.decipher(playerInfo.streaming_data?.server_abr_streaming_url);
const cfg = playerInfo.player_config
?.media_common_config
?.media_ustreamer_request_config
?.video_playback_ustreamer_config;
return { url, cfg };
}

const { url: serverAbrUrl, cfg: ustreamerConfig } = await extractSabrConfig(info);
if (!serverAbrUrl || !ustreamerConfig) {
window.Android.dlError('Missing SABR config');
return;
}

const rawUstreamerConfig = typeof ustreamerConfig === 'string' ? ustreamerConfig : JSON.stringify(ustreamerConfig);
const adaptiveFormats = streamingData.adaptive_formats ?? [];
const sabrFormats = adaptiveFormats.map(f => buildSabrFormat(f));






async function downloadSABRStream(videoItag,audioItag,isWebm,langId,enabledTrack){
  
  
if(!Android.isWebViewSupported()){
  Android.showToast("Please Update your WebView.");
  return;
}
if(!Android.hasStoragePermission()){
  return;
}

Android.showToast("Download Started");


const containerExt = isWebm == "true" ? 'webm' : 'mp4';

// ── Grab the absolute lowest qualities to feed to the Black Hole 

const lowestAudio = audioOnly.sort((a, b) => (a.bitrate || 0) - (b.bitrate || 0))[0].itag;

const lowestVideo = adaptiveFormats
.filter(f => f.width)
.sort((a, b) => (a.bitrate || 0) - (b.bitrate || 0))[0].itag;

const trashSabrAudio = sabrFormats.filter(s=> s.itag==lowestAudio)[0];
const trashSabrVideo =sabrFormats.filter(s=> s.itag==lowestVideo)[0];


const targetSabrVideo=sabrFormats.filter(s=> s.itag==videoItag)[0] || trashSabrVideo;

var targetSabrAudio;

if(langId != "undefined"){
targetSabrAudio = sabrFormats.filter(s=> s.itag==audioItag && s.audioTrackId == langId)[0] || trashSabrAudio;
}else{
targetSabrAudio = sabrFormats.filter(s=> s.itag==audioItag)[0] || trashSabrAudio;
}


const sabrStream = new SabrStream({
videoId: videoId,
cpn: info.cpn, 
serverAbrStreamingUrl: serverAbrUrl,
videoPlaybackUstreamerConfig: rawUstreamerConfig,
formats: sabrFormats,
poToken: placeholderPoToken ?? undefined, 
clientInfo: {
clientName: 1, // WEB
clientVersion: yt.session.context.client.clientVersion,
osName: 'Windows',
osVersion: '10.0',
},
durationMs: (info.basic_info.duration ?? 0) * 1000,
fetch: async (input, init = {}) => {
const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
return fetch(url, { ...init, mode: 'cors', credentials: 'include' });
},
});

sabrStream.on('reloadPlayerResponse', async () => {
try {
const freshInfo = await yt.getBasicInfo(videoId, { client: 'WEB' });
const { url: newUrl, cfg: newCfg } = await extractSabrConfig(freshInfo);
if (newUrl) sabrStream.setStreamingURL(newUrl);
if (newCfg) sabrStream.setUstreamerConfig(typeof newCfg === 'string' ? newCfg : JSON.stringify(newCfg));
} catch (e) {}
});

let isTokenApplied = false;
sabrStream.on('streamProtectionStatusUpdate', async (data) => {
if ((data.status === 2 || data.status === 3) && !isTokenApplied) {
isTokenApplied = true;
try {
const fullToken = await fullTokenPromise; 
if (fullToken) sabrStream.poToken = fullToken;
} catch (err) {}
}
});


const { videoStream ,audioStream} = await sabrStream.start({
preferMp4: !isWebm,  
preferH264: !isWebm, 
videoFormat: () => targetSabrVideo, 
audioFormat: () => targetSabrAudio,
enabledTrackTypes:enabledTrack,
});

const durationSec = info.basic_info.duration || 0;



const stamp = new Date().getTime();
const nice = info.basic_info.title;
const estOf = (t) => t.contentLength || (t.bitrate ? Math.floor((t.bitrate * durationSec) / 8) : 0);

if (enabledTrack == EnabledTrackTypes.AUDIO_ONLY) {
  const est = estOf(targetSabrAudio);
  const fn = "yv_" + stamp + "_a.mp4";
  await pipeToDisk(audioStream, fn, est, (t) => {
    window.Android.onDownloadProgress("Audio", est > 0 ? Math.min(99, Math.round(t * 100 / est)) : -1, t);
  });
  window.Android.dlDone(fn, nice, "audio");
} else if (enabledTrack == EnabledTrackTypes.VIDEO_AND_AUDIO) {
  const estV = estOf(targetSabrVideo), estA = estOf(targetSabrAudio);
  const vfn = "yv_" + stamp + "_v.mp4";
  const afn = "yv_" + stamp + "_a.mp4";
  let vb = 0, ab = 0;
  const rep = () => {
    const tot = estV + estA;
    window.Android.onDownloadProgress("Video", tot > 0 ? Math.min(99, Math.round((vb + ab) * 100 / tot)) : -1, vb + ab);
  };
  await Promise.all([
    pipeToDisk(videoStream, vfn, estV, (t) => { vb = t; rep(); }),
    pipeToDisk(audioStream, afn, estA, (t) => { ab = t; rep(); })
  ]);
  window.Android.dlMux(vfn, afn, nice, "");
} else {
  const est = estOf(targetSabrVideo);
  const fn = "yv_" + stamp + "_v.mp4";
  await pipeToDisk(videoStream, fn, est, (t) => {
    window.Android.onDownloadProgress("Video", est > 0 ? Math.min(99, Math.round(t * 100 / est)) : -1, t);
  });
  window.Android.dlDone(fn, nice, "video");
}
}   // end downloadSABRStream


window.yvdlStart = async function (sel) {
  try {
    await __yvdlReady;
    await downloadSABRStream(sel.videoItag, sel.audioItag, "false", sel.langId == null ? "undefined" : String(sel.langId), EnabledTrackTypes[sel.track]);
  } catch (e) {
    window.Android.dlError(String((e && e.message) || e));
  }
};
__yvdlResolve();

} catch (e) {
  window.Android.dlError(String((e && e.message) || e));
}
};
window.yvdlRun();
