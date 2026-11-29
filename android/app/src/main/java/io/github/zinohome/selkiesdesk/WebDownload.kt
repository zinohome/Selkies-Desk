package io.github.zinohome.selkiesdesk

import android.content.ContentResolver
import android.net.Uri
import android.util.Base64
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

internal class WebDownload(private val view: WebView) {
    private val token = UUID.randomUUID().toString()
    private val messages = Channel<Part>(1)
    private data class Part(val data: String, val reply: JavaScriptReplyProxy)

    fun receive(source: WebView, message: String?, reply: JavaScriptReplyProxy) {
        if (source !== view || message == null || !message.startsWith("$token:")) return
        val data = message.substring(token.length + 1)
        if (data.length <= 44_000) messages.trySend(Part(data, reply))
    }

    suspend fun save(resolver: ContentResolver, destination: Uri, address: String) {
        view.evaluateJavascript(
            "window.selkiesDeskDownload?.(${JSONObject.quote(token)}, ${JSONObject.quote(address)})", null
        )
        val output = withContext(Dispatchers.IO) { resolver.openOutputStream(destination) } ?: throw IOException()
        try {
            while (true) {
                val part = withTimeout(20_000) { messages.receive() }
                if (part.data == "end") return
                if (!part.data.startsWith("chunk:")) throw IOException()
                withContext(Dispatchers.IO) { output.write(Base64.decode(part.data.drop(6), Base64.DEFAULT)) }
                part.reply.postMessage(token)
            }
        } finally {
            withContext(Dispatchers.IO + NonCancellable) { output.close() }
            messages.cancel()
            runCatching { view.evaluateJavascript("window.selkiesDeskCancelDownload?.(${JSONObject.quote(token)})", null) }
        }
    }

    companion object {
        const val BRIDGE = "SelkiesDeskDownload"
        val SCRIPT = """
            if (window === top) {
                const pending = new Map();
                const files = new Map();
                document.addEventListener('click', event => {
                    const anchor = event.target.closest?.('a[download]');
                    if (!anchor?.href.startsWith('blob:') || !anchor.download) return;
                    if (files.size >= 16) files.delete(files.keys().next().value);
                    files.set(anchor.href, {
                        name: anchor.download,
                        response: fetch(anchor.href).catch(() => null)
                    });
                }, true);
                window.selkiesDeskDownloadName = address => files.get(address)?.name;
                SelkiesDeskDownload.onmessage = event => pending.get(event.data)?.(true);
                window.selkiesDeskCancelDownload = token => pending.get(token)?.(false);
                window.selkiesDeskDownload = async (token, address) => {
                    let stream;
                    try {
                        const url = new URL(address);
                        if (url.origin !== location.origin) throw new Error();
                        const file = files.get(address);
                        files.delete(address);
                        const response = file ? await file.response : await fetch(url, { redirect: 'error' });
                        if (!response?.ok || !response.body) throw new Error();
                        stream = response.body.getReader();
                        for (let part = await stream.read(); !part.done; part = await stream.read()) {
                            for (let offset = 0; offset < part.value.length; offset += 32768) {
                                const bytes = part.value.subarray(offset, offset + 32768);
                                const accepted = await new Promise(resolve => {
                                    pending.set(token, resolve);
                                    const data = btoa(String.fromCharCode(...bytes));
                                    SelkiesDeskDownload.postMessage(token + ':chunk:' + data);
                                });
                                if (!accepted) return;
                            }
                        }
                        SelkiesDeskDownload.postMessage(token + ':end');
                    } catch (_) {
                        SelkiesDeskDownload.postMessage(token + ':error');
                    } finally {
                        pending.delete(token);
                        if (stream) await stream.cancel().catch(() => {});
                    }
                };
            }
        """.trimIndent()
    }
}
