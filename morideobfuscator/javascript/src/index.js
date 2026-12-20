import Innertube, {
  ClientType,
  Constants,
  JsAnalyzer,
  JsExtractor,
  JsMatchers,
  Platform,
  Player,
  Utils,
} from "youtubei.js/web.bundle";
import {
  CustomEvent,
  File,
  FormData,
  Headers,
  ReadableStream,
  Request,
  Response,
  base64ToBytes,
  bytesToBase64,
  fetch,
  installWebPlatform,
} from "./web-platform.js";
import { applyGvsPoToken } from "./stream-url.js";

const RUNTIME_VERSION = "18.0.0";
const SUPPORTED_AUDIO_MIME_TYPES = new Set([
  "audio/mp4",
  "audio/webm",
  "audio/ogg",
  "audio/mpeg",
  "audio/3gpp",
]);
// Vibra: a music video can replace the player's cover. We resolve a small ascending ladder
// of video-only tiers in the best hardware-decoded codec so playback can fast-start at low
// resolution and safely upgrade once smooth playback and bandwidth headroom are proven.
const ARTWORK_VIDEO_MIME_TYPES = new Set(["video/mp4", "video/webm"]);
const ARTWORK_VIDEO_CODECS = ["avc1", "vp9", "vp09"];
const ARTWORK_VIDEO_MIN_HEIGHT = 144;
const ARTWORK_VIDEO_START_MAX_HEIGHT = 280;
const ARTWORK_VIDEO_STANDARD_MAX_HEIGHT = 480;
const ARTWORK_VIDEO_HIGH_MAX_HEIGHT = 720;
const ARTWORK_VIDEO_HIGH_MAX_FPS = 30;
const ARTWORK_VIDEO_HIGH_MAX_BITRATE = 2_600_000;
const ARTWORK_VIDEO_METERED_MAX_HEIGHT = 360;
const YTMUSIC_CLIENT = "YTMUSIC";
const ANONYMOUS_CLIENT = "MWEB";
const ANONYMOUS_DIRECT_CLIENT = "VISIONOS";
const AUTHENTICATED_CLIENT = "WEB_CREATOR";
const TRANSIENT_FAILURE_KINDS = new Set(["NETWORK", "TIMEOUT"]);
const FALLBACK_CLIENT_FAILURE_KINDS = new Set(["NO_FORMAT", "UNAVAILABLE"]);
const YTMUSIC_CLIENT_VERSION = "1.20260708.06.00";
const AUTHENTICATED_CLIENT_VERSION = "1.20260708.06.00";
const CATALOG_DURATION_TOLERANCE_SECONDS = 2;
const MAX_CATALOG_REPLACEMENT_CANDIDATES = 5;
const AUTH_COOKIE_NAMES = ["SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID"];
const FAILURE_KINDS = new Set([
  "LOGIN_REQUIRED",
  "UNAVAILABLE",
  "NO_FORMAT",
  "PO_TOKEN",
  "DECIPHER",
  "NETWORK",
  "HTTP",
  "TIMEOUT",
  "INVALID_RESPONSE",
  "INTERNAL",
]);

installWebPlatform();
Constants.CLIENTS.YTMUSIC.VERSION = YTMUSIC_CLIENT_VERSION;
Constants.CLIENTS.WEB_CREATOR.VERSION = AUTHENTICATED_CLIENT_VERSION;
Constants.CLIENTS.VISIONOS.VERSION = "0.1";
Constants.CLIENTS.VISIONOS.DEVICE_MODEL = "RealityDevice14,1";
Constants.CLIENTS.VISIONOS.OS_VERSION = "1.3.21O771";
Constants.CLIENTS.VISIONOS.USER_AGENT =
  "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15";

class AndroidCache {
  get cache_dir() {
    return "android";
  }

  async get(key) {
    const encoded = await globalThis.__archiveTuneCacheRead(String(key));
    return encoded ? base64ToBytes(encoded).buffer : undefined;
  }

  async set(key, value) {
    const bytes = value instanceof ArrayBuffer ? new Uint8Array(value) : new Uint8Array(value.buffer);
    await globalThis.__archiveTuneCacheWrite(
      JSON.stringify({ key: String(key), value: bytesToBase64(bytes) }),
    );
  }

  async remove(key) {
    await globalThis.__archiveTuneCacheRemove(String(key));
  }
}

Platform.load({
  runtime: "unknown",
  server: true,
  Cache: AndroidCache,
  sha1Hash: globalThis.__archiveTuneSha1,
  uuidv4: globalThis.__archiveTuneUuid,
  eval(data, environment) {
    const names = Object.keys(environment || {});
    const values = names.map((name) => environment[name]);
    return new Function(...names, `"use strict";\n${data.output}`)(...values);
  },
  fetch,
  Request,
  Response,
  Headers,
  FormData,
  File,
  ReadableStream,
  CustomEvent,
});

let session;
let sessionIdentity;
let catalogSession;
let catalogSessionIdentity;
let cachedPlayer;
let preWarmPlayerPromise;
let stagedPlayerId;
let stagedPlayerSource;

function normalizedString(value) {
  const normalized = typeof value === "string" ? value.trim() : "";
  return normalized || undefined;
}

function cookieValue(cookie, name) {
  const prefix = `${name}=`;
  for (const entry of cookie.split(";")) {
    const normalized = entry.trim();
    if (!normalized.startsWith(prefix)) continue;
    return normalizedString(normalized.slice(prefix.length));
  }
  return undefined;
}

function youtubeiCookie(value) {
  const cookie = normalizedString(value);
  if (!cookie || cookieValue(cookie, AUTH_COOKIE_NAMES[0])) return cookie;
  const authenticationValue = AUTH_COOKIE_NAMES
    .slice(1)
    .map((name) => cookieValue(cookie, name))
    .find(Boolean);
  return authenticationValue ? `${cookie}; SAPISID=${authenticationValue}` : cookie;
}

function delegatedSessionId(value) {
  const dataSyncId = normalizedString(value);
  if (!dataSyncId) return undefined;
  const separatorIndex = dataSyncId.indexOf("||");
  if (separatorIndex <= 0 || separatorIndex + 2 >= dataSyncId.length) return undefined;
  return normalizedString(dataSyncId.slice(0, separatorIndex));
}

function createSessionIdentity(request) {
  return JSON.stringify({
    authFingerprint: request.authFingerprint,
    cookie: request.cookie,
    visitorData: request.visitorData,
    dataSyncId: request.dataSyncId,
    sessionPoToken: request.sessionPoToken,
    language: request.language,
    location: request.location,
    timezone: request.timezone,
  });
}

async function getSession(request) {
  const identity = createSessionIdentity(request);
  if (session && identity === sessionIdentity) return session;
  const cookie = youtubeiCookie(request.cookie);
  const authenticated = Boolean(cookie);
  session = await Innertube.create({
    cache: new AndroidCache(),
    client_type: ClientType.MUSIC,
    cookie,
    visitor_data: normalizedString(request.visitorData),
    on_behalf_of_user: authenticated ? delegatedSessionId(request.dataSyncId) : undefined,
    po_token: normalizedString(request.sessionPoToken),
    lang: normalizedString(request.language) || "en",
    location: normalizedString(request.location) || "US",
    timezone: normalizedString(request.timezone) || "UTC",
    generate_session_locally: true,
    retrieve_innertube_config: false,
    retrieve_player: false,
    enable_session_cache: false,
    fetch,
  });
  sessionIdentity = identity;
  stagedPlayerId = undefined;
  stagedPlayerSource = undefined;
  return session;
}

function createCatalogSessionIdentity(request) {
  return JSON.stringify({
    language: request.language,
    location: request.location,
    timezone: request.timezone,
  });
}

async function getCatalogSession(request) {
  const identity = createCatalogSessionIdentity(request);
  if (catalogSession && identity === catalogSessionIdentity) return catalogSession;
  catalogSession = await Innertube.create({
    cache: new AndroidCache(),
    client_type: ClientType.MUSIC,
    lang: normalizedString(request.language) || "en",
    location: normalizedString(request.location) || "US",
    timezone: normalizedString(request.timezone) || "UTC",
    generate_session_locally: true,
    retrieve_innertube_config: false,
    retrieve_player: false,
    enable_session_cache: false,
    fetch,
  });
  catalogSessionIdentity = identity;
  return catalogSession;
}

function bitrateOf(format) {
  return Number(format.average_bitrate || format.bitrate || 0);
}

function sampleRateOf(format) {
  return Number(format.audio_sample_rate || 0);
}

function isEligibleAudioFormat(format) {
  const mimeType = String(format.mime_type || "").split(";", 1)[0].toLowerCase();
  return Boolean(format.has_audio) &&
    !format.has_video &&
    !format.is_type_otf &&
    !format.fair_play_key_uri &&
    !format.drm_track_type &&
    !(format.drm_families && format.drm_families.length) &&
    SUPPORTED_AUDIO_MIME_TYPES.has(mimeType) &&
    Boolean(format.url || format.signature_cipher || format.cipher);
}

function compareFormats(first, second) {
  return bitrateOf(first) - bitrateOf(second) ||
    sampleRateOf(first) - sampleRateOf(second) ||
    String(first.itag).localeCompare(String(second.itag));
}

function preferredFormat(formats, request) {
  const effectiveQuality = request.quality === "AUTO"
    ? request.networkMetered ? "HIGH" : "HIGHEST"
    : request.quality;
  const target = effectiveQuality === "LOW" ? 70000 : effectiveQuality === "HIGH" ? 160000 : null;
  if (target === null) return formats[formats.length - 1];
  const notAboveTarget = formats.filter((format) => bitrateOf(format) <= target);
  return notAboveTarget.length ? notAboveTarget[notAboveTarget.length - 1] : formats[0];
}

function selectedFormat(formats, request) {
  const sorted = [...formats].sort(compareFormats);
  const pinned = request.pinnedItag
    ? sorted.find((format) => Number(format.itag) === Number(request.pinnedItag))
    : undefined;
  if (pinned) return pinned;
  const original = sorted.filter((format) => format.is_original);
  const primary = original.length ? original : sorted;
  return preferredFormat(primary, request);
}

function artworkVideoCodecRank(format) {
  const codecs = /codecs="([^"]+)"/.exec(String(format.mime_type || ""))?.[1] || "";
  const rank = ARTWORK_VIDEO_CODECS.findIndex((codec) => codecs.startsWith(codec));
  return rank < 0 ? ARTWORK_VIDEO_CODECS.length : rank;
}

function fpsOf(format) {
  return Number(format.fps || 0);
}

function isEligibleArtworkVideoFormat(format, maxHeight) {
  const mimeType = String(format.mime_type || "").split(";", 1)[0].toLowerCase();
  const height = Number(format.height || 0);
  const fps = fpsOf(format);
  const bitrate = bitrateOf(format);
  if (height > ARTWORK_VIDEO_STANDARD_MAX_HEIGHT) {
    if (fps > ARTWORK_VIDEO_HIGH_MAX_FPS) return false;
    if (bitrate > ARTWORK_VIDEO_HIGH_MAX_BITRATE) return false;
  }
  return Boolean(format.has_video) &&
    !format.has_audio &&
    !format.is_type_otf &&
    !format.drm_track_type &&
    !(format.drm_families && format.drm_families.length) &&
    ARTWORK_VIDEO_MIME_TYPES.has(mimeType) &&
    artworkVideoCodecRank(format) < ARTWORK_VIDEO_CODECS.length &&
    height >= ARTWORK_VIDEO_MIN_HEIGHT &&
    height <= maxHeight &&
    Boolean(format.url || format.signature_cipher || format.cipher);
}

function compareLightestArtworkFormat(first, second) {
  const firstHighFps = fpsOf(first) > ARTWORK_VIDEO_HIGH_MAX_FPS ? 1 : 0;
  const secondHighFps = fpsOf(second) > ARTWORK_VIDEO_HIGH_MAX_FPS ? 1 : 0;
  return firstHighFps - secondHighFps ||
    bitrateOf(first) - bitrateOf(second) ||
    Number(first.height || 0) - Number(second.height || 0);
}

function pickBucketFormat(formats, minHeight, maxHeight, preferHighestHeight) {
  const inBucket = formats.filter((format) => {
    const h = Number(format.height || 0);
    return h >= minHeight && h <= maxHeight;
  });
  if (inBucket.length === 0) return undefined;
  return [...inBucket].sort((first, second) => {
    const heightDelta = preferHighestHeight
      ? Number(second.height || 0) - Number(first.height || 0)
      : Number(first.height || 0) - Number(second.height || 0);
    return heightDelta || compareLightestArtworkFormat(first, second);
  })[0];
}

// Builds an ascending quality ladder (240p -> 480p -> 720p on Wi-Fi, 240p -> 360p on metered)
// in the best hardware-decoded codec family so playback can fast-start and safely upgrade.
function selectedArtworkVideoFormats(info, request) {
  const maxHeight = request.networkMetered
    ? ARTWORK_VIDEO_METERED_MAX_HEIGHT
    : ARTWORK_VIDEO_HIGH_MAX_HEIGHT;
  const eligible = (info.streaming_data?.adaptive_formats || [])
    .filter((format) => isEligibleArtworkVideoFormat(format, maxHeight));
  if (eligible.length === 0) return [];

  const bestCodecRank = Math.min(...eligible.map(artworkVideoCodecRank));
  const sameCodec = eligible.filter((format) => artworkVideoCodecRank(format) === bestCodecRank);

  const selected = [];
  const pushDistinct = (candidate) => {
    if (!candidate) return;
    const height = Number(candidate.height || 0);
    const prev = selected[selected.length - 1];
    if (prev && height <= Number(prev.height || 0)) return;
    selected.push(candidate);
  };

  // Tier 0: Fast-start (prefer 240p; fall back to lowest available rendition if 240p is absent).
  const start = pickBucketFormat(sameCodec, 200, ARTWORK_VIDEO_START_MAX_HEIGHT, true) ||
    [...sameCodec].sort((a, b) =>
      Number(a.height || 0) - Number(b.height || 0) || compareLightestArtworkFormat(a, b))[0];
  pushDistinct(start);

  // Tier 1: Standard crisp target (360p on metered, 480p preferred on unmetered).
  if (request.networkMetered) {
    pushDistinct(pickBucketFormat(sameCodec, 300, ARTWORK_VIDEO_METERED_MAX_HEIGHT, true));
  } else {
    const standard =
      pickBucketFormat(sameCodec, 400, ARTWORK_VIDEO_STANDARD_MAX_HEIGHT, true) ||
      pickBucketFormat(sameCodec, 300, ARTWORK_VIDEO_STANDARD_MAX_HEIGHT, true);
    pushDistinct(standard);
    // Tier 2: High target (up to 720p <= 30fps, capped bitrate) on unmetered only.
    pushDistinct(pickBucketFormat(sameCodec, ARTWORK_VIDEO_STANDARD_MAX_HEIGHT + 1, ARTWORK_VIDEO_HIGH_MAX_HEIGHT, true));
  }

  return selected;
}

// Never fails the audio resolution: without a usable video the player keeps the cover.
async function resolveArtworkVideo(youtube, request, info, supportsGvsPoToken, pinnedPlayer) {
  if (!request.artworkVideo) return null;
  try {
    const formats = selectedArtworkVideoFormats(info, request);
    if (formats.length === 0) return null;
    const needsPlayer = formats.some(formatNeedsPlayer);
    const player = needsPlayer
      ? (pinnedPlayer?.data ? pinnedPlayer : await getPlayer(youtube, pinnedPlayer))
      : undefined;
    const variants = [];
    for (const format of formats) {
      try {
        const url = applyGvsPoToken(new URL(await format.decipher(player)), {
          supportsGvsPoToken,
          videoPoToken: request.videoPoToken,
          sessionPoToken: request.sessionPoToken,
        });
        if (url.protocol !== "https:" || url.searchParams.get("sabr") === "1") continue;
        variants.push({
          url: url.toString(),
          mimeType: String(format.mime_type).split(";", 1)[0],
          width: Number(format.width || 0),
          height: Number(format.height || 0),
          bitrate: bitrateOf(format),
          fps: fpsOf(format),
          expiresAtMs: extractExpiry(url, info.streaming_data?.expires),
        });
      } catch {
        // Skip a broken tier rather than failing the remaining working tiers.
      }
    }
    if (variants.length === 0) return null;
    const primary = variants[0];
    return {
      url: primary.url,
      mimeType: primary.mimeType,
      width: primary.width,
      height: primary.height,
      bitrate: primary.bitrate,
      fps: primary.fps,
      expiresAtMs: Math.min(...variants.map((variant) => variant.expiresAtMs)),
      variants,
    };
  } catch {
    return null;
  }
}

function formatNeedsPlayer(format) {
  if (format.signature_cipher || format.cipher) return true;
  const url = normalizedString(format.url);
  if (!url) return false;
  return new URL(url).searchParams.has("n");
}

function playerError(message, kind, httpStatus) {
  const error = new Error(message);
  error.kind = kind;
  if (httpStatus) error.httpStatus = httpStatus;
  return error;
}

async function getCurrentPlayerId() {
  const response = await fetch(new URL("/iframe_api", Constants.URLS.YT_BASE));
  if (!response.ok) {
    throw playerError(
      `youtubei.js player ID request failed with HTTP ${response.status}`,
      "HTTP",
      response.status,
    );
  }
  const source = await response.text();
  const playerId = /player\\\/([A-Za-z0-9._-]+)\\\//.exec(source)?.[1];
  if (!playerId) {
    throw playerError("youtubei.js could not extract the current player ID", "DECIPHER");
  }
  return playerId;
}

async function downloadPlayerSource(playerId) {
  const url = new URL(
    `/s/player/${playerId}/player_es6.vflset/en_US/base.js`,
    Constants.URLS.YT_BASE,
  );
  const response = await fetch(url, {
    headers: {
      "user-agent": Utils.getRandomUserAgent("desktop"),
    },
  });
  if (!response.ok) {
    throw playerError(
      `youtubei.js player script request failed with HTTP ${response.status}`,
      "HTTP",
      response.status,
    );
  }
  const source = await response.text();
  if (!source) {
    throw playerError("youtubei.js returned an empty player script", "INVALID_RESPONSE");
  }
  return source;
}

function extractSignatureTimestamp(source) {
  const values = new Set(
    [...source.matchAll(/signatureTimestamp\s*:\s*(\d{5,})/g)].map((match) => match[1]),
  );
  if (values.size !== 1) {
    throw playerError("youtubei.js could not extract the player signature timestamp", "DECIPHER");
  }
  const timestamp = Number(values.values().next().value);
  if (!Number.isSafeInteger(timestamp) || timestamp <= 0) {
    throw playerError("youtubei.js returned an invalid player signature timestamp", "DECIPHER");
  }
  return timestamp;
}

function extractPlayerData(source) {
  const functionName = "nsigFunction";
  const analyzer = new JsAnalyzer(source, {
    extractions: [{ friendlyName: functionName, match: JsMatchers.nsigMatcher }],
  });
  const data = new JsExtractor(analyzer).buildScript({
    disallowSideEffectInitializers: true,
  });
  if (!data.exported.includes(functionName)) {
    throw playerError("youtubei.js could not extract the player decipher function", "DECIPHER");
  }
  return data;
}

function notifyActivePlayerId(playerId) {
  if (playerId && typeof globalThis.__archiveTuneSetActivePlayerId === "function") {
    globalThis.__archiveTuneSetActivePlayerId(playerId);
  }
}

function preferredPlayerIdFromHost() {
  if (typeof globalThis.__archiveTunePreferredPlayerId !== "function") return undefined;
  return normalizedString(globalThis.__archiveTunePreferredPlayerId());
}

function isPlayerValidInHost(playerId) {
  if (!playerId) return false;
  if (typeof globalThis.__archiveTuneIsPlayerValid !== "function") return true;
  return Boolean(globalThis.__archiveTuneIsPlayerValid(playerId));
}

async function loadCachedPlayerById(playerId) {
  const normalizedId = normalizedString(playerId);
  if (!normalizedId) return undefined;
  const cache = new AndroidCache();
  const cached = await Player.fromCache(cache, normalizedId);
  if (Number(cached?.signature_timestamp) > 0 && cached.data) {
    return cached;
  }
  if (cached) await cache.remove(normalizedId);
  return undefined;
}

async function resolveCachedPlayerFromDisk(excludePlayerId) {
  const preferredId = preferredPlayerIdFromHost();

  // 1. Hot-swap / memory hit: reuse cachedPlayer when it is still valid and matches preferredId.
  if (
    Number(cachedPlayer?.signature_timestamp) > 0 &&
    cachedPlayer.data &&
    cachedPlayer.player_id !== excludePlayerId &&
    isPlayerValidInHost(cachedPlayer.player_id) &&
    (!preferredId || cachedPlayer.player_id === preferredId)
  ) {
    return cachedPlayer;
  }

  // 2. Load preferredId from YoutubeiDiskCache (~10 ms, hot-swap without restarting Primary).
  if (preferredId && preferredId !== excludePlayerId) {
    const loaded = await loadCachedPlayerById(preferredId);
    if (loaded) {
      cachedPlayer = loaded;
      return loaded;
    }
  }

  // 3. Fallback to any other valid playerId in YoutubeiDiskCache (up to 2 valid cached players).
  if (typeof globalThis.__archiveTuneValidCachedPlayerIds === "function") {
    const idsJson = await globalThis.__archiveTuneValidCachedPlayerIds("");
    const ids = JSON.parse(idsJson || "[]");
    for (const candidateId of ids) {
      if (!candidateId || candidateId === preferredId || candidateId === excludePlayerId) continue;
      const loaded = await loadCachedPlayerById(candidateId);
      if (loaded) {
        cachedPlayer = loaded;
        return loaded;
      }
    }
  }

  // 4. Keep an already-loaded valid in-memory player if preferredId failed to deserialize.
  if (
    Number(cachedPlayer?.signature_timestamp) > 0 &&
    cachedPlayer.data &&
    cachedPlayer.player_id !== excludePlayerId &&
    isPlayerValidInHost(cachedPlayer.player_id)
  ) {
    return cachedPlayer;
  }

  return undefined;
}

async function ensurePlayerMetadata(youtube, options = {}) {
  const { forceFresh = false, invalidatedPlayerId = undefined } = options;

  // Stale-While-Revalidate: immediately serve any valid player from memory or YoutubeiDiskCache
  // without issuing HTTP /iframe_api or parsing base.js on the Play critical path.
  if (!forceFresh) {
    const cached = await resolveCachedPlayerFromDisk(invalidatedPlayerId);
    if (cached) {
      cached.po_token = youtube.session.po_token;
      youtube.session.player = cached;
      stagedPlayerId = undefined;
      stagedPlayerSource = undefined;
      notifyActivePlayerId(cached.player_id);
      return cached;
    }
  }

  // Critical path synchronous fallback ONLY when:
  // (a) YoutubeiDiskCache is completely empty, or
  // (b) decipher failed with a stale/invalid player.
  // Delegated to Kotlin's single-flight coordinator so Play joins any in-flight isolated parse.
  if (typeof globalThis.__archiveTuneEnsureFreshPlayer === "function") {
    const freshPlayerId = normalizedString(
      await globalThis.__archiveTuneEnsureFreshPlayer(invalidatedPlayerId || ""),
    );
    if (freshPlayerId) {
      const freshPlayer = await loadCachedPlayerById(freshPlayerId);
      if (freshPlayer) {
        freshPlayer.po_token = youtube.session.po_token;
        cachedPlayer = freshPlayer;
        youtube.session.player = freshPlayer;
        stagedPlayerId = undefined;
        stagedPlayerSource = undefined;
        notifyActivePlayerId(freshPlayer.player_id);
        return freshPlayer;
      }
    }
  }

  // Fallback path if host coordinator bridge is unavailable.
  const playerId = await getCurrentPlayerId();
  const cache = new AndroidCache();
  const cached = await Player.fromCache(cache, playerId);
  if (Number(cached?.signature_timestamp) > 0 && cached.data) {
    cached.po_token = youtube.session.po_token;
    cachedPlayer = cached;
    youtube.session.player = cached;
    stagedPlayerId = undefined;
    stagedPlayerSource = undefined;
    notifyActivePlayerId(cached.player_id);
    return cached;
  }
  if (cached) await cache.remove(playerId);

  const source = await downloadPlayerSource(playerId);
  const player = new Player(playerId, extractSignatureTimestamp(source));
  player.po_token = youtube.session.po_token;
  youtube.session.player = player;
  stagedPlayerId = playerId;
  stagedPlayerSource = source;
  return player;
}

async function getPlayer(youtube, pinnedPlayer) {
  if (pinnedPlayer?.data && Number(pinnedPlayer.signature_timestamp) > 0) {
    pinnedPlayer.po_token = youtube.session.po_token;
    return pinnedPlayer;
  }
  const metadata = pinnedPlayer || await ensurePlayerMetadata(youtube);
  if (metadata.data) {
    cachedPlayer = metadata;
    return metadata;
  }

  const source = stagedPlayerId === metadata.player_id && stagedPlayerSource
    ? stagedPlayerSource
    : await downloadPlayerSource(metadata.player_id);
  try {
    const player = await Player.fromSource(metadata.player_id, {
      cache: new AndroidCache(),
      signature_timestamp: metadata.signature_timestamp,
      data: extractPlayerData(source),
    });
    player.po_token = youtube.session.po_token;
    cachedPlayer = player;
    youtube.session.player = player;
    notifyActivePlayerId(player.player_id);
    return player;
  } finally {
    stagedPlayerId = undefined;
    stagedPlayerSource = undefined;
  }
}

async function preWarmPlayerFromDiskInternal() {
  const cached = await resolveCachedPlayerFromDisk(undefined);
  if (!cached) {
    return { ready: false, playerId: "", source: "empty" };
  }
  notifyActivePlayerId(cached.player_id);
  return { ready: true, playerId: cached.player_id, source: "disk" };
}

async function preWarmPlayerFromDisk() {
  try {
    if (!preWarmPlayerPromise) {
      preWarmPlayerPromise = preWarmPlayerFromDiskInternal().finally(() => {
        preWarmPlayerPromise = undefined;
      });
    }
    const result = await preWarmPlayerPromise;
    return JSON.stringify({ ok: true, value: result });
  } catch (error) {
    return JSON.stringify({
      ok: false,
      error: normalizedFailure(error),
    });
  }
}

async function extractAndCachePlayer(playerId) {
  try {
    const normalizedId = normalizedString(playerId);
    if (!normalizedId) {
      throw playerError("Missing player ID for extraction", "INVALID_RESPONSE");
    }
    const cache = new AndroidCache();
    // Reuse already-valid disk cache entries (e.g. legacy files created prior to manifest rollout).
    const existing = await Player.fromCache(cache, normalizedId);
    if (Number(existing?.signature_timestamp) > 0 && existing.data) {
      return JSON.stringify({
        ok: true,
        value: {
          playerId: normalizedId,
          signatureTimestamp: existing.signature_timestamp,
          source: "disk",
        },
      });
    }
    if (existing) await cache.remove(normalizedId);

    const source = await downloadPlayerSource(normalizedId);
    const signatureTimestamp = extractSignatureTimestamp(source);
    const data = extractPlayerData(source);
    await Player.fromSource(normalizedId, {
      cache,
      signature_timestamp: signatureTimestamp,
      data,
    });
    return JSON.stringify({
      ok: true,
      value: {
        playerId: normalizedId,
        signatureTimestamp,
        source: "network",
      },
    });
  } catch (error) {
    return JSON.stringify({
      ok: false,
      error: normalizedFailure(error),
    });
  }
}

function extractExpiry(url, streamingDataExpiry) {
  const parsedExpiry = streamingDataExpiry instanceof Date
    ? streamingDataExpiry.getTime()
    : Number(streamingDataExpiry);
  if (Number.isFinite(parsedExpiry) && parsedExpiry > Date.now()) return parsedExpiry;
  const value = Number(new URL(url).searchParams.get("expire"));
  return Number.isFinite(value) && value > 0 ? value * 1000 : Date.now() + 300000;
}

function thumbnailUrl(basicInfo) {
  const thumbnails = basicInfo?.thumbnail;
  if (!Array.isArray(thumbnails) || thumbnails.length === 0) return undefined;
  return normalizedString(thumbnails[thumbnails.length - 1]?.url);
}

function playbackTrackingUrl(info) {
  return normalizedString(info.page?.[0]?.playback_tracking?.videostats_playback_url);
}

function playbackUserAgent(youtube, client) {
  const clientUserAgent = Constants.CLIENTS[client]?.USER_AGENT ||
    Object.values(Constants.CLIENTS).find((candidate) => candidate.NAME === client)?.USER_AGENT;
  return normalizedString(clientUserAgent) ||
    normalizedString(youtube.session.context?.client?.userAgent);
}

function failureMessage(error, fallback = "youtubei.js resolution failed") {
  if (typeof error === "string") return normalizedString(error) || fallback;
  if (!error || typeof error !== "object") return fallback;
  return normalizedString(error.message) ||
    normalizedString(error.info?.reason) ||
    normalizedString(error.info?.message) ||
    normalizedString(error.info?.error_type) ||
    normalizedString(error.info?.status) ||
    fallback;
}

function structuredFailureKind(error) {
  if (!error || typeof error !== "object") return undefined;
  const candidates = [error.kind, error.info?.error_type, error.info?.status, error.status];
  for (const candidate of candidates) {
    const value = normalizedString(candidate)?.toUpperCase().replace(/[ -]+/g, "_");
    if (!value) continue;
    if (FAILURE_KINDS.has(value)) return value;
    if (
      value === "AGE_CHECK_REQUIRED" ||
      value === "AGE_RESTRICTED" ||
      value === "AGE_VERIFICATION_REQUIRED" ||
      value === "CONTENT_CHECK_REQUIRED" ||
      value === "AUTH_REQUIRED"
    ) return "LOGIN_REQUIRED";
    if (
      value === "UNPLAYABLE" ||
      value === "VIDEO_UNAVAILABLE" ||
      value === "CONTENT_UNAVAILABLE"
    ) return "UNAVAILABLE";
    if (value === "NO_STREAMING_DATA" || value === "FORMAT_NOT_FOUND") return "NO_FORMAT";
    if (value === "SIGNATURE_DECIPHER_FAILED" || value === "NSIG_DECIPHER_FAILED") return "DECIPHER";
    if (value === "FETCH_ERROR" || value === "FETCH_FAILED") return "NETWORK";
  }
  return undefined;
}

function parsedHttpErrorInfo(error) {
  if (typeof error?.info !== "string") return undefined;
  try {
    return JSON.parse(error.info);
  } catch {
    return undefined;
  }
}

function httpStatusOf(error) {
  const candidates = [error?.httpStatus, error?.status, error?.response?.status];
  const info = parsedHttpErrorInfo(error);
  candidates.push(info?.error?.code, info?.code);
  for (const candidate of candidates) {
    const status = Number(candidate);
    if (Number.isInteger(status) && status >= 100 && status <= 599) return status;
  }
  const match = /status code (\d{3})/i.exec(String(error?.message || ""));
  if (!match) return undefined;
  const status = Number(match[1]);
  return status >= 100 && status <= 599 ? status : undefined;
}

function failureKind(error) {
  const structured = structuredFailureKind(error);
  if (structured) return structured;
  if (httpStatusOf(error)) return "HTTP";
  const message = failureMessage(error);
  const normalized = message.toLowerCase();
  if (
    normalized.includes("sign in") ||
    normalized.includes("login required") ||
    normalized.includes("confirm your age") ||
    normalized.includes("age-restricted")
  ) return "LOGIN_REQUIRED";
  if (normalized.includes("unavailable") || normalized.includes("private video")) return "UNAVAILABLE";
  if (normalized.includes("format")) return "NO_FORMAT";
  if (normalized.includes("decipher") || normalized.includes("signature") || normalized.includes("nsig")) return "DECIPHER";
  if (normalized.includes("timed out") || normalized.includes("timeout")) return "TIMEOUT";
  if (normalized.includes("http ")) return "HTTP";
  if (error instanceof TypeError && normalized.includes("network")) return "NETWORK";
  return "INTERNAL";
}

function normalizedFailure(error, fallbackMessage) {
  const failure = {
    kind: failureKind(error),
    message: failureMessage(error, fallbackMessage),
  };
  const httpStatus = httpStatusOf(error);
  return httpStatus ? { ...failure, httpStatus } : failure;
}

function playabilityError(status, reason) {
  const error = new Error(reason || `YouTube playability status: ${status}`);
  const reasonKind = failureKind(error);
  error.kind = reasonKind === "LOGIN_REQUIRED"
    ? reasonKind
    : structuredFailureKind({ status }) || (reasonKind === "INTERNAL" ? "UNAVAILABLE" : reasonKind);
  return error;
}

function catalogMetadataKey(value) {
  return normalizedString(value)
    ?.normalize("NFKD")
    .toLowerCase()
    .replace(/[\p{M}\p{P}\p{S}\s]+/gu, "");
}

function catalogIdentity(info) {
  const basicInfo = info?.basic_info;
  const isAutoGeneratedCatalogEntry = /Auto-generated by YouTube\.\s*$/i.test(
    normalizedString(basicInfo?.short_description) || "",
  );
  if (
    !basicInfo ||
    !isAutoGeneratedCatalogEntry ||
    basicInfo.is_private === true ||
    basicInfo.is_live === true ||
    basicInfo.is_live_content === true
  ) return undefined;

  const title = normalizedString(basicInfo.title);
  const author = normalizedString(basicInfo.author);
  const channelId = normalizedString(basicInfo.channel_id);
  const durationSeconds = Number(basicInfo.duration || 0);
  const titleKey = catalogMetadataKey(title);
  const authorKey = catalogMetadataKey(author);
  const albumNames = [...new Set(
    (Array.isArray(basicInfo.keywords) ? basicInfo.keywords : [])
      .map(normalizedString)
      .filter(Boolean)
      .filter((keyword) => {
        const key = catalogMetadataKey(keyword);
        return key && key !== titleKey && key !== authorKey;
      }),
  )];
  if (!title || !channelId || !titleKey || !Number.isFinite(durationSeconds) || durationSeconds <= 0) {
    return undefined;
  }
  if (albumNames.length === 0) return undefined;
  return {
    title,
    titleKey,
    author,
    channelId,
    durationSeconds,
    albumKeys: new Set(albumNames.map(catalogMetadataKey)),
    query: [title, author, ...albumNames].filter(Boolean).join(" "),
  };
}

function catalogSearchCandidates(search, identity, requestedMediaId) {
  return (search?.contents || [])
    .flatMap((section) => section?.contents || [])
    .filter((candidate) =>
      candidate?.item_type === "song" &&
      normalizedString(candidate.id) !== requestedMediaId &&
      catalogMetadataKey(candidate.title) === identity.titleKey &&
      identity.albumKeys.has(catalogMetadataKey(candidate.album?.name)) &&
      (candidate.artists || []).some(
        (artist) => normalizedString(artist?.channel_id) === identity.channelId,
      ),
    )
    .slice(0, MAX_CATALOG_REPLACEMENT_CANDIDATES);
}

function isSameCatalogRecording(info, identity) {
  const basicInfo = info?.basic_info;
  const durationSeconds = Number(basicInfo?.duration || 0);
  return normalizedString(info?.playability_status?.status) === "OK" &&
    catalogMetadataKey(basicInfo?.title) === identity.titleKey &&
    Number.isFinite(durationSeconds) &&
    Math.abs(durationSeconds - identity.durationSeconds) <= CATALOG_DURATION_TOLERANCE_SECONDS;
}

async function resolveCatalogReplacement(youtube, request, sourceInfo) {
  if (request.allowCatalogReplacement === false) return undefined;
  if (!normalizedString(request.cookie)) return undefined;
  const identity = catalogIdentity(sourceInfo);
  if (!identity) return undefined;
  const catalog = await getCatalogSession(request);
  const search = await catalog.music.search(identity.query, { type: "song" });
  const candidates = catalogSearchCandidates(search, identity, request.mediaId);
  if (candidates.length !== 1) return undefined;

  const candidate = candidates[0];
  const videoPoToken = normalizedString(
    await globalThis.__archiveTuneVideoPoToken(candidate.id),
  );
  if (!videoPoToken) {
    const error = new Error("youtubei.js could not mint a content-bound playback token");
    error.kind = "PO_TOKEN";
    throw error;
  }
  const replacementRequest = {
    ...request,
    mediaId: candidate.id,
    videoPoToken,
  };
  const replacementPlayer = await ensurePlayerMetadata(youtube);
  const info = await youtube.getBasicInfo(candidate.id, {
    client: YTMUSIC_CLIENT,
    po_token: videoPoToken,
  });
  if (!isSameCatalogRecording(info, identity)) return undefined;
  return resolveWithClient(
    youtube,
    replacementRequest,
    YTMUSIC_CLIENT,
    info,
    replacementPlayer,
  );
}

async function resolveWithClient(
  youtube,
  request,
  client,
  preparedInfo,
  preparedPlayer,
  allowStaleRetry = true,
) {
  const supportsGvsPoToken =
    client === YTMUSIC_CLIENT ||
    client === AUTHENTICATED_CLIENT ||
    client === ANONYMOUS_CLIENT;
  // Pin a single Player instance before getBasicInfo so the signatureTimestamp sent in
  // player-response and the nsig/signature decipher function always belong to the exact same playerId.
  const requestPlayer = preparedInfo
    ? preparedPlayer
    : (supportsGvsPoToken ? await ensurePlayerMetadata(youtube) : undefined);
  const info = preparedInfo ||
    await youtube.getBasicInfo(request.mediaId, {
      client,
      po_token: supportsGvsPoToken ? normalizedString(request.videoPoToken) : undefined,
    });
  const status = normalizedString(info.playability_status?.status);
  const reason = normalizedString(info.playability_status?.reason);
  if (status && status !== "OK") {
    const error = playabilityError(status, reason);
    error.videoInfo = info;
    throw error;
  }
  const formats = [
    ...(info.streaming_data?.adaptive_formats || []),
    ...(info.streaming_data?.formats || []),
  ].filter(isEligibleAudioFormat);
  if (formats.length === 0) {
    const sabrOnly = Boolean(info.streaming_data?.server_abr_streaming_url);
    const error = new Error(
      reason || (sabrOnly ? `YouTube offered only SABR streams to ${client}` : "No direct audio format"),
    );
    error.kind = "NO_FORMAT";
    throw error;
  }

  const format = selectedFormat(formats, request);
  let player;
  try {
    player = formatNeedsPlayer(format) ? await getPlayer(youtube, requestPlayer) : undefined;
  } catch (cause) {
    if (failureKind(cause) !== "INTERNAL") throw cause;
    const error = new Error(failureMessage(cause, "youtubei.js could not prepare URL deciphering"));
    error.kind = "DECIPHER";
    throw error;
  }
  let url;
  let decipherFailed = false;
  let decipherFailure;
  try {
    url = await format.decipher(player);
  } catch (cause) {
    decipherFailed = true;
    decipherFailure = cause;
  }
  let parsedUrl;
  if (!decipherFailed) {
    try {
      parsedUrl = applyGvsPoToken(new URL(url), {
        supportsGvsPoToken,
        videoPoToken: request.videoPoToken,
        sessionPoToken: request.sessionPoToken,
      });
      if (parsedUrl.searchParams.get("n")?.startsWith("enhanced_except_")) {
        decipherFailed = true;
        decipherFailure = new Error("youtubei.js nsig decipher returned enhanced_except error");
      }
    } catch (cause) {
      decipherFailed = true;
      decipherFailure = cause;
    }
  }
  if (decipherFailed) {
    // If deciphering failed using a cached player, invalidate that playerId, refresh synchronously
    // via single-flight, and retry the entire client resolution ONCE so sts matches the new player.
    if (allowStaleRetry && !preparedInfo && player?.player_id) {
      const failedPlayerId = player.player_id;
      cachedPlayer = undefined;
      youtube.session.player = undefined;
      await ensurePlayerMetadata(youtube, {
        forceFresh: true,
        invalidatedPlayerId: failedPlayerId,
      });
      return resolveWithClient(youtube, request, client, undefined, undefined, false);
    }
    const error = new Error(
      failureMessage(decipherFailure, "youtubei.js could not decipher the audio URL"),
    );
    error.kind = "DECIPHER";
    throw error;
  }
  if (parsedUrl.protocol !== "https:" && parsedUrl.protocol !== "http:") {
    const error = new Error("youtubei.js returned an unsupported audio URL");
    error.kind = "DECIPHER";
    throw error;
  }
  const mime = String(format.mime_type || "audio/webm");
  const mimeType = mime.split(";", 1)[0];
  const codecs = /codecs="([^"]+)"/.exec(mime)?.[1] || "";
  const basicInfo = info.basic_info || {};
  const isMusicClient = client === YTMUSIC_CLIENT;
  const headers = {
    Accept: "*/*",
  };
  if (supportsGvsPoToken) {
    headers.Origin = isMusicClient ? "https://music.youtube.com" : "https://www.youtube.com";
    headers.Referer = isMusicClient ? "https://music.youtube.com/" : "https://www.youtube.com/";
  }
  const userAgent = playbackUserAgent(youtube, client);
  if (userAgent) headers["User-Agent"] = userAgent;
  const audioConfig = info.player_config?.audio_config;
  const activePlayer = player || requestPlayer;
  return {
    url: parsedUrl.toString(),
    headers,
    formatId: Number(format.itag),
    mimeType,
    codecs,
    bitrate: bitrateOf(format),
    sampleRate: sampleRateOf(format) || null,
    contentLength: Number(format.content_length || 0),
    expiresAtMs: extractExpiry(parsedUrl, info.streaming_data?.expires),
    runtimeVersion: RUNTIME_VERSION,
    playerId: normalizedString(activePlayer?.player_id) || null,
    title: normalizedString(basicInfo.title),
    durationSeconds: Number(basicInfo.duration || 0) || null,
    thumbnailUrl: thumbnailUrl(basicInfo),
    loudnessDb: Number.isFinite(format.loudness_db)
      ? format.loudness_db
      : Number.isFinite(audioConfig?.loudness_db) ? audioConfig.loudness_db : null,
    perceptualLoudnessDb: Number.isFinite(audioConfig?.perceptual_loudness_db)
      ? audioConfig.perceptual_loudness_db
      : null,
    playbackTrackingUrl: playbackTrackingUrl(info),
    artworkVideo: await resolveArtworkVideo(youtube, request, info, supportsGvsPoToken, activePlayer),
  };
}

async function resolveWithClients(youtube, request, clients) {
  let primaryFailure;
  for (const client of clients) {
    try {
      return await resolveWithClient(youtube, request, client);
    } catch (error) {
      const kind = failureKind(error);
      if (!primaryFailure) {
        if (!FALLBACK_CLIENT_FAILURE_KINDS.has(kind)) throw error;
        primaryFailure = error;
        continue;
      }
      if (TRANSIENT_FAILURE_KINDS.has(kind)) throw error;
      primaryFailure.message = `${primaryFailure.message}; ${client}: ${failureMessage(error)}`;
      if (!FALLBACK_CLIENT_FAILURE_KINDS.has(kind)) break;
    }
  }
  throw primaryFailure;
}

function parseRequest(requestJson) {
  const request = JSON.parse(requestJson);
  if (!/^[A-Za-z0-9_-]{6,32}$/.test(String(request.mediaId || ""))) {
    const error = new Error("Invalid YouTube media ID");
    error.kind = "INVALID_RESPONSE";
    throw error;
  }
  return request;
}

async function prepare(requestJson) {
  try {
    await getSession(parseRequest(requestJson));
    return JSON.stringify({ ok: true });
  } catch (error) {
    return JSON.stringify({ ok: false, error: normalizedFailure(error) });
  }
}

async function resolvePrepared(requestJson) {
  try {
    const request = parseRequest(requestJson);
    const identity = createSessionIdentity(request);
    if (!session || identity !== sessionIdentity) {
      const error = new Error("youtubei.js session was not prepared");
      error.kind = "INTERNAL";
      throw error;
    }
    const authenticated = Boolean(normalizedString(request.cookie));
    const clients = authenticated
      ? [YTMUSIC_CLIENT, AUTHENTICATED_CLIENT]
      : [ANONYMOUS_DIRECT_CLIENT, YTMUSIC_CLIENT, ANONYMOUS_CLIENT];
    let value;
    try {
      value = await resolveWithClients(session, request, clients);
    } catch (error) {
      if (failureKind(error) !== "UNAVAILABLE" || !error.videoInfo) throw error;
      value = await resolveCatalogReplacement(session, request, error.videoInfo);
      if (!value) throw error;
    }
    return JSON.stringify({ ok: true, value });
  } catch (error) {
    return JSON.stringify({
      ok: false,
      error: normalizedFailure(error),
    });
  } finally {
    stagedPlayerId = undefined;
    stagedPlayerSource = undefined;
  }
}

globalThis.ArchiveTuneYoutubei = Object.freeze({
  version: RUNTIME_VERSION,
  prepare,
  resolvePrepared,
  preWarmPlayer: preWarmPlayerFromDisk,
  preWarmPlayerFromDisk,
  extractAndCachePlayer,
  reset() {
    session = undefined;
    sessionIdentity = undefined;
    catalogSession = undefined;
    catalogSessionIdentity = undefined;
    stagedPlayerId = undefined;
    stagedPlayerSource = undefined;
  },
});
