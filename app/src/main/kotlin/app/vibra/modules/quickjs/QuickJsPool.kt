/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.quickjs

import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.SecretGuard
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.evaluate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.json.JSONObject
import timber.log.Timber
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sandboxed LRU pool of QuickJS VMs for BitChord Spine JS modules.
 * Each module can scale up to [ENGINES_PER_MODULE] interpreters with exclusive per-call leases.
 */
class QuickJsPool(
    baseHttpClient: OkHttpClient,
) {
    private val sandboxClient: OkHttpClient = ModuleUrlGuard.buildSandboxedClient(baseHttpClient)
        .newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private inner class Pool(val jsCode: String, val fetchBase: String) {
        val free: Channel<QuickJs> = Channel(Channel.UNLIMITED) { undelivered ->
            release(this, undelivered)
        }
        var started = 0
        var closed = false
    }

    private val engineLock = Any()
    private val pools = LinkedHashMap<String, Pool>(16, 0.75f, true)

    fun isLoaded(moduleId: String): Boolean =
        synchronized(engineLock) { pools.containsKey(moduleId) }

    suspend fun loadModule(moduleId: String, jsCode: String, fetchBase: String = ""): Result<Unit> {
        val evicted = synchronized(engineLock) {
            if (pools.containsKey(moduleId)) return Result.success(Unit)
            buildList {
                while (pools.size >= MAX_MODULES) {
                    val oldestId = pools.keys.firstOrNull() ?: break
                    pools.remove(oldestId)?.let { addAll(closePoolLocked(it)) }
                }
            }
        }
        evicted.forEach { runCatching { it.close() } }

        return withContext(Dispatchers.Default) {
            val qjs = try {
                newEngine(moduleId, jsCode, fetchBase)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                return@withContext Result.failure(t)
            }
            var cancelled = false
            val duplicate = synchronized(engineLock) {
                if (!coroutineContext.isActive) {
                    cancelled = true
                    false
                } else if (pools.containsKey(moduleId)) {
                    true
                } else {
                    val pool = Pool(jsCode, fetchBase).apply {
                        started = 1
                        free.trySend(qjs)
                    }
                    pools[moduleId] = pool
                    false
                }
            }
            if (cancelled) {
                runCatching { qjs.close() }
                throw CancellationException("QuickJS module load cancelled")
            }
            if (duplicate) {
                runCatching { qjs.close() }
            }
            Result.success(Unit)
        }
    }

    suspend fun callExport(moduleId: String, functionName: String, args: List<String>): Result<String> {
        val pool = synchronized(engineLock) { pools[moduleId] }
            ?: return Result.failure(IllegalStateException("QuickJS module $moduleId is not loaded"))

        return withContext(Dispatchers.Default) {
            val qjs = try {
                acquire(moduleId, pool)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                return@withContext Result.failure(t)
            }
            try {
                callOn(qjs, functionName, args)
            } finally {
                release(pool, qjs)
            }
        }
    }

    fun unload(moduleId: String) {
        val toClose = synchronized(engineLock) {
            val removed = pools.remove(moduleId) ?: return
            closePoolLocked(removed)
        }
        toClose.forEach { runCatching { it.close() } }
    }

    fun unloadByPrefix(prefix: String) {
        val toClose = synchronized(engineLock) {
            val matchingKeys = pools.keys.filter { it.startsWith(prefix) }
            if (matchingKeys.isEmpty()) return
            matchingKeys.flatMap { key -> pools.remove(key)?.let(::closePoolLocked).orEmpty() }
        }
        toClose.forEach { runCatching { it.close() } }
    }

    fun unloadAll() {
        val toClose = synchronized(engineLock) {
            pools.values.flatMap(::closePoolLocked).also { pools.clear() }
        }
        toClose.forEach { runCatching { it.close() } }
    }

    private fun closePoolLocked(pool: Pool): List<QuickJs> {
        pool.closed = true
        pool.free.close()
        val idle = mutableListOf<QuickJs>()
        while (true) {
            val qjs = pool.free.tryReceive().getOrNull() ?: break
            idle += qjs
        }
        return idle
    }

    private fun release(pool: Pool, qjs: QuickJs) {
        val shouldClose = synchronized(engineLock) {
            if (pool.closed) {
                true
            } else {
                !pool.free.trySend(qjs).isSuccess
            }
        }
        if (shouldClose) {
            runCatching { qjs.close() }
        }
    }

    private suspend fun acquire(moduleId: String, pool: Pool): QuickJs {
        val createNew = synchronized(engineLock) {
            if (pool.closed) throw IllegalStateException("QuickJS module $moduleId was unloaded")
            pool.free.tryReceive().getOrNull()?.let { return it }
            if (pool.started < ENGINES_PER_MODULE) {
                pool.started++
                true
            } else {
                false
            }
        }
        if (!createNew) {
            val qjs = pool.free.receive()
            val shouldClose = synchronized(engineLock) { pool.closed }
            if (shouldClose) {
                runCatching { qjs.close() }
                throw IllegalStateException("QuickJS module $moduleId was unloaded")
            }
            return qjs
        }
        val fresh = try {
            newEngine(moduleId, pool.jsCode, pool.fetchBase)
        } catch (t: Throwable) {
            synchronized(engineLock) { pool.started-- }
            throw t
        }
        val shouldClose = synchronized(engineLock) {
            if (pool.closed) {
                pool.started--
                true
            } else {
                false
            }
        }
        if (shouldClose) {
            runCatching { fresh.close() }
            throw IllegalStateException("QuickJS module $moduleId was unloaded")
        }
        return fresh
    }

    private suspend fun newEngine(moduleId: String, jsCode: String, fetchBase: String): QuickJs {
        val qjs = QuickJs.create(Dispatchers.Default)
        qjs.maxStackSize = 512 * 1024L
        val timers = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()
        try {
            qjs.function<String, Unit>("__vibraLog") { msg ->
                Timber.tag(TAG).d("[qjs:%s] %s", moduleId, SecretGuard.redact(msg))
            }
            qjs.asyncFunction<String, Unit>("__vibraDelay") { spec ->
                val sep = spec.indexOf(':')
                val id = if (sep > 0) spec.substring(0, sep).toIntOrNull() ?: 0 else 0
                val ms = (if (sep > 0) spec.substring(sep + 1).toLongOrNull() else spec.toLongOrNull()) ?: 0L
                val clamped = ms.coerceIn(0L, 15_000L)
                if (clamped > 0L) {
                    val gate = CompletableDeferred<Unit>()
                    if (id > 0) timers[id] = gate
                    try {
                        withTimeoutOrNull(clamped) { gate.await() }
                    } finally {
                        if (id > 0) timers.remove(id)
                    }
                }
            }
            qjs.function<Int, Unit>("__vibraClearTimer") { id ->
                timers.remove(id)?.complete(Unit)
            }
            qjs.asyncFunction<String, String>("__vibraFetch") { requestJson ->
                withContext(Dispatchers.IO) {
                    executeJsFetch(moduleId, requestJson, fetchBase)
                }
            }
            qjs.evaluate<Any?>(POLYFILLS)

            val cleanCode = preprocessModuleCode(jsCode)
            val initScript = """
                var __spine_iife_error = null;
                var __spine_mod = (function() {
                    try {
                        var module = { exports: {} };
                        var exports = module.exports;
                        var self = {};
                        $cleanCode
                        if (module.exports && (module.exports.searchTracks || module.exports.getTrackStreamUrl)) {
                            return module.exports;
                        }
                        if (exports && (exports.searchTracks || exports.getTrackStreamUrl)) {
                            return exports;
                        }
                        var fallback = {};
                        if (typeof searchTracks === 'function') fallback.searchTracks = searchTracks;
                        if (typeof getTrackStreamUrl === 'function') fallback.getTrackStreamUrl = getTrackStreamUrl;
                        return fallback;
                    } catch(e) {
                        __spine_iife_error = e && e.message ? e.message : String(e);
                        return {};
                    }
                })();
                __spine_iife_error || 'ok'
            """.trimIndent()

            val status = qjs.evaluate<String>(initScript)
            if (status != "ok") {
                throw IllegalStateException("Module init error: $status")
            }
            return qjs
        } catch (t: Throwable) {
            timers.values.forEach { it.complete(Unit) }
            timers.clear()
            runCatching { qjs.close() }
            throw t
        }
    }

    private suspend fun callOn(
        qjs: QuickJs,
        functionName: String,
        args: List<String>,
    ): Result<String> = try {
        val fnLiteral = JsonPrimitive(functionName).toString()
        val fnType = qjs.evaluate<String>("typeof __spine_mod[$fnLiteral]")
        if (fnType != "function") {
            throw IllegalStateException("Missing export: $functionName")
        }
        val joinedArgs = args.joinToString(", ")
        qjs.evaluate<Any?>(
            """
            var __spine_resolved_json = undefined;
            (async function() {
                var __fn = __spine_mod[$fnLiteral];
                try {
                    var out = await __fn($joinedArgs);
                    __spine_resolved_json = typeof out === 'string' ? out : JSON.stringify(out ?? {});
                } catch(e) {
                    __spine_resolved_json = JSON.stringify({ error: e && e.message ? e.message : String(e) });
                }
            })();
            """.trimIndent(),
        )
        Result.success(qjs.evaluate<String>("__spine_resolved_json || '{}'"))
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private fun executeJsFetch(moduleId: String, requestJson: String, fetchBase: String): String {
        val req = JSONObject(requestJson)
        val rawUrl = req.optString("url", "")
        val resolvedUrl = resolveUrl(rawUrl, fetchBase)
        val method = req.optString("method", "GET")
        val headersObj = req.optJSONObject("headers")
        val headers = buildMap {
            if (headersObj != null) {
                val keys = headersObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, headersObj.optString(k, ""))
                }
            }
            if (keys.none { it.equals("user-agent", ignoreCase = true) }) {
                put("User-Agent", DEFAULT_USER_AGENT)
            }
        }
        val bodyStr = if (req.isNull("body")) null else req.optString("body", "").takeIf { it.isNotEmpty() }
        val contentType = headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value

        val resp = ModuleUrlGuard.executeSandboxed(
            client = sandboxClient,
            moduleId = "qjs.$moduleId",
            url = resolvedUrl,
            method = method,
            headers = headers,
            body = bodyStr?.toByteArray(Charsets.UTF_8),
            contentType = contentType,
        )
        return JSONObject().apply {
            put("status", resp.code)
            put("ok", resp.isSuccessful)
            put("headers", JSONObject(resp.headers))
            put("body", resp.text)
        }.toString()
    }

    private fun resolveUrl(raw: String, fetchBase: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return trimmed
        if (fetchBase.isBlank()) return trimmed
        if (trimmed.startsWith("/")) {
            val uri = runCatching { URI(fetchBase) }.getOrNull()
            if (uri != null && !uri.scheme.isNullOrBlank() && !uri.rawAuthority.isNullOrBlank()) {
                return "${uri.scheme}://${uri.rawAuthority}$trimmed"
            }
        }
        val cleanBase = fetchBase.trimEnd('/')
        return if (trimmed.startsWith("/")) "$cleanBase$trimmed" else "$cleanBase/$trimmed"
    }

    private fun preprocessModuleCode(code: String): String {
        val trimmed = code.trim()
        val exportMatch = Regex("""^export\s+const\s+\w+\s*=\s*`""").find(trimmed)
        if (exportMatch != null) {
            val contentStart = exportMatch.range.last + 1
            var i = contentStart
            while (i < trimmed.length) {
                if (trimmed[i] == '\\' && i + 1 < trimmed.length) {
                    i += 2
                    continue
                }
                if (trimmed[i] == '`') {
                    return trimmed.substring(contentStart, i).trim()
                }
                i++
            }
        }
        return trimmed
            .replace(Regex("""^\s*export\s+default\s+(?=function|class|const|let|var|async)""", RegexOption.MULTILINE), "")
            .replace(Regex("""^\s*export\s+default\s+""", RegexOption.MULTILINE), "module.exports = ")
            .replace(Regex("""^\s*export\s+async\s+function\s+(\w+)""", RegexOption.MULTILINE), "exports.$1 = async function $1")
            .replace(Regex("""^\s*export\s+function\s+(\w+)""", RegexOption.MULTILINE), "exports.$1 = function $1")
            .replace(Regex("""^\s*export\s+(?:const|let|var)\s+(\w+)\s*=""", RegexOption.MULTILINE), "exports.$1 =")
            .replace(Regex("""\bexport\s*\{[^}]*\}\s*;?"""), "")
    }

    companion object {
        private const val TAG = "QuickJsPool"
        private const val MAX_MODULES = 12
        private const val ENGINES_PER_MODULE = 3
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

        private val POLYFILLS = """
            var console = {
                log: function() { __vibraLog(Array.prototype.slice.call(arguments).join(' ')); },
                warn: function() { __vibraLog('WARN: ' + Array.prototype.slice.call(arguments).join(' ')); },
                error: function() { __vibraLog('ERR: ' + Array.prototype.slice.call(arguments).join(' ')); },
                info: function() { __vibraLog(Array.prototype.slice.call(arguments).join(' ')); },
                debug: function() {}
            };
            var globalThis = typeof globalThis !== 'undefined' ? globalThis : this;
            var window = globalThis;
            if (typeof AbortController === 'undefined') {
                var AbortController = function() { this.signal = { aborted: false }; };
                AbortController.prototype.abort = function() { this.signal.aborted = true; };
            }
            if (typeof Object.assign !== 'function') {
                Object.assign = function(target) {
                    if (target == null) throw new TypeError('Cannot convert undefined or null to object');
                    var to = Object(target);
                    for (var i = 1; i < arguments.length; i++) {
                        var src = arguments[i];
                        if (src != null) {
                            for (var k in src) {
                                if (Object.prototype.hasOwnProperty.call(src, k)) to[k] = src[k];
                            }
                        }
                    }
                    return to;
                };
            }
            if (typeof AggregateError === 'undefined') {
                var AggregateError = function(errors, message) {
                    this.errors = errors || [];
                    this.message = message || '';
                    this.name = 'AggregateError';
                };
                AggregateError.prototype = Object.create(Error.prototype);
            }
            if (typeof Promise.any !== 'function') {
                Promise.any = function(promises) {
                    return new Promise(function(resolve, reject) {
                        var errors = [];
                        var remaining = promises.length;
                        if (remaining === 0) { reject(new AggregateError([], 'All promises were rejected')); return; }
                        promises.forEach(function(p, i) {
                            Promise.resolve(p).then(resolve, function(e) {
                                errors[i] = e;
                                remaining--;
                                if (remaining === 0) reject(new AggregateError(errors, 'All promises were rejected'));
                            });
                        });
                    });
                };
            }
            if (typeof Promise.allSettled !== 'function') {
                Promise.allSettled = function(promises) {
                    return Promise.all(promises.map(function(p) {
                        return Promise.resolve(p).then(
                            function(value) { return { status: 'fulfilled', value: value }; },
                            function(reason) { return { status: 'rejected', reason: reason }; }
                        );
                    }));
                };
            }
            if (typeof atob === 'undefined') {
                var atob = function(input) {
                    var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
                    var str = String(input).replace(/=+${'$'}/, '');
                    var output = '';
                    for (var bc = 0, bs, buffer, idx = 0; buffer = str.charAt(idx++); ~buffer && (bs = bc % 4 ? bs * 64 + buffer : buffer, bc++ % 4) ? output += String.fromCharCode(255 & bs >> (-2 * bc & 6)) : 0) {
                        buffer = chars.indexOf(buffer);
                    }
                    return output;
                };
            }
            if (typeof btoa === 'undefined') {
                var btoa = function(input) {
                    var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
                    var str = String(input);
                    var output = '';
                    for (var block, charCode, idx = 0, map = chars; str.charAt(idx | 0) || (map = '=', idx % 1); output += map.charAt(63 & block >> 8 - idx % 1 * 8)) {
                        charCode = str.charCodeAt(idx += 3 / 4);
                        block = block << 8 | charCode;
                    }
                    return output;
                };
            }
            if (typeof URL === 'undefined') {
                var URL = function(url) {
                    this.href = String(url);
                    var m = this.href.match(/^([a-zA-Z][a-zA-Z0-9+.-]*):\/\/([^\/?#]+)([^?#]*)(\?[^#]*)?(#.*)?$/);
                    this.protocol = m ? (m[1] + ':') : '';
                    this.host = m ? m[2] : '';
                    this.hostname = this.host.split(':')[0];
                    this.pathname = m ? (m[3] || '/') : '/';
                    this.search = m && m[4] ? m[4] : '';
                };
            }
            var __vibraTimerSeq = 0;
            var __vibraTimers = {};
            function setTimeout(fn, ms) {
                var id = ++__vibraTimerSeq;
                __vibraTimers[id] = true;
                var delayMs = Number(ms) || 0;
                __vibraDelay(id + ':' + delayMs).then(function() {
                    if (__vibraTimers[id]) {
                        delete __vibraTimers[id];
                        if (typeof fn === 'function') fn();
                    }
                });
                return id;
            }
            function clearTimeout(id) {
                if (__vibraTimers[id]) {
                    delete __vibraTimers[id];
                    __vibraClearTimer(Number(id) || 0);
                }
            }
            function Headers(init) {
                this._map = {};
                if (init) {
                    var keys = Object.keys(init);
                    for (var i = 0; i < keys.length; i++) {
                        this._map[keys[i].toLowerCase()] = String(init[keys[i]]);
                    }
                }
            }
            Headers.prototype.get = function(k) { return this._map[String(k).toLowerCase()] || null; };
            Headers.prototype.has = function(k) { return String(k).toLowerCase() in this._map; };
            Headers.prototype.set = function(k, v) { this._map[String(k).toLowerCase()] = String(v); };
            function URLSearchParams(init) {
                this._entries = [];
                if (typeof init === 'string') {
                    var s = init.charAt(0) === '?' ? init.slice(1) : init;
                    if (s) {
                        var parts = s.split('&');
                        for (var i = 0; i < parts.length; i++) {
                            var eq = parts[i].indexOf('=');
                            if (eq >= 0) this._entries.push([decodeURIComponent(parts[i].slice(0, eq)), decodeURIComponent(parts[i].slice(eq + 1))]);
                            else this._entries.push([decodeURIComponent(parts[i]), '']);
                        }
                    }
                } else if (init && typeof init === 'object') {
                    var keys = Object.keys(init);
                    for (var j = 0; j < keys.length; j++) this._entries.push([keys[j], String(init[keys[j]])]);
                }
            }
            URLSearchParams.prototype.append = function(k, v) { this._entries.push([String(k), String(v)]); };
            URLSearchParams.prototype.set = function(k, v) {
                this._entries = this._entries.filter(function(e) { return e[0] !== String(k); });
                this._entries.push([String(k), String(v)]);
            };
            URLSearchParams.prototype.toString = function() {
                return this._entries.map(function(e) { return encodeURIComponent(e[0]) + '=' + encodeURIComponent(e[1]); }).join('&');
            };
            async function fetch(url, opts) {
                opts = opts || {};
                if (opts.signal && opts.signal.aborted) throw new Error('Aborted');
                var hdrs = {};
                if (opts.headers) {
                    if (typeof opts.headers === 'string') {
                        try { hdrs = JSON.parse(opts.headers); } catch (_) {}
                    } else if (opts.headers._map) {
                        hdrs = opts.headers._map;
                    } else {
                        hdrs = opts.headers;
                    }
                }
                var body = null;
                if (opts.body !== undefined && opts.body !== null) {
                    body = typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body);
                }
                var payload = JSON.stringify({
                    url: String(url),
                    method: (opts.method || 'GET').toUpperCase(),
                    headers: hdrs,
                    body: body
                });
                var raw = await __vibraFetch(payload);
                var res = JSON.parse(raw);
                return {
                    status: res.status,
                    ok: res.ok,
                    statusText: res.ok ? 'OK' : 'Error',
                    headers: new Headers(res.headers || {}),
                    text: async function() { return res.body || ''; },
                    json: async function() { return JSON.parse(res.body || 'null'); },
                    clone: function() { return this; }
                };
            }
        """.trimIndent()
    }
}
