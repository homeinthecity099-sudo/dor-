package com.example.io

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Generates clean offline printable HTML tables directly through Android's native PrintManager
 * (prints to any printer or saves directly to PDF with zero network requests).
 */
object PrintHelper {

  fun printTable(
    context: Context,
    jobTitle: String,
    subtitle: String,
    headers: List<String>,
    rows: List<List<String>>,
  ) {
    val webView = WebView(context)
    webView.settings.javaScriptEnabled = false
    webView.settings.blockNetworkLoads = true

    val headerHtml = headers.joinToString("") { "<th>${escapeHtml(it)}</th>" }
    val bodyHtml = if (rows.isEmpty()) {
      "<tr><td colspan=\"${headers.size}\" style=\"text-align:center;padding:16px;\">No records</td></tr>"
    } else {
      rows.joinToString("") { row ->
        "<tr>${row.joinToString("") { "<td>${escapeHtml(it)}</td>" }}</tr>"
      }
    }

    val html = """
      <!DOCTYPE html>
      <html>
      <head>
        <meta charset="UTF-8"/>
        <style>
          body { font-family: sans-serif; color: #0f172a; margin: 16px; }
          h1 { color: #0f5c5c; font-size: 18px; margin: 0 0 4px 0; }
          p { color: #475569; font-size: 11px; margin: 0 0 12px 0; }
          table { width: 100%; border-collapse: collapse; font-size: 10px; }
          th { background: #0f5c5c; color: #ffffff; padding: 6px; text-align: left; border: 1px solid #cbd5e1; }
          td { padding: 5px 6px; border: 1px solid #cbd5e1; vertical-align: top; }
          tr:nth-child(even) td { background: #f8fafc; }
        </style>
      </head>
      <body>
        <h1>${escapeHtml(jobTitle)}</h1>
        <p>${escapeHtml(subtitle)}</p>
        <table><thead><tr>$headerHtml</tr></thead><tbody>$bodyHtml</tbody></table>
      </body>
      </html>
    """.trimIndent()

    webView.webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

      override fun onPageFinished(view: WebView?, url: String?) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter = webView.createPrintDocumentAdapter(jobTitle)
        printManager.print(
          jobTitle,
          adapter,
          PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape())
            .build(),
        )
      }
    }
    webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
  }

  private fun escapeHtml(text: String): String =
    text.replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
}
