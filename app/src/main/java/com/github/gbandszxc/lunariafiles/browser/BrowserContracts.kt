package com.github.gbandszxc.lunariafiles.browser

import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import java.util.Locale

private val htmlExtensions = setOf("html", "htm", "xhtml")

internal fun isHtmlFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in htmlExtensions

internal fun FileItem.isHtmlDocument(): Boolean =
    kind != FileKind.Directory && !isReparsePoint && isHtmlFileName(name)

internal object BrowserContracts {
    private const val PREFIX = "com.github.gbandszxc.lunariafiles"

    const val ACTION_OPEN_BROWSER = "$PREFIX.action.OPEN_BROWSER"
    const val ACTION_OPEN_HTML_SESSION = "$PREFIX.action.OPEN_HTML_SESSION"
    const val ACTION_OPEN_HTML_AS_TEXT = "$PREFIX.action.OPEN_HTML_AS_TEXT"
    const val ACTION_OPEN_DOWNLOADED_FILE = "$PREFIX.action.OPEN_DOWNLOADED_FILE"
    const val ACTION_INSTALL_PACKAGE_FILE = "$PREFIX.action.INSTALL_PACKAGE_FILE"
    const val ACTION_CLEAR_WEBVIEW_DATA = "$PREFIX.action.CLEAR_WEBVIEW_DATA"
    const val ACTION_ENQUEUE_DOWNLOAD = "$PREFIX.action.ENQUEUE_BROWSER_DOWNLOAD"
    const val ACTION_CANCEL_DOWNLOAD = "$PREFIX.action.CANCEL_BROWSER_DOWNLOAD"
    const val ACTION_DOWNLOAD_STATE_CHANGED = "$PREFIX.action.BROWSER_DOWNLOAD_STATE"
    const val ACTION_REQUEST_DOWNLOADS_SYNC = "$PREFIX.action.REQUEST_BROWSER_DOWNLOADS_SYNC"

    const val EXTRA_URL = "extra_url"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_OPEN_IN_NEW_TAB = "extra_open_in_new_tab"

    const val EXTRA_SOURCE_KEY = "extra_source_key"
    const val EXTRA_FILE_PATH = "extra_file_path"
    const val EXTRA_FILE_NAME = "extra_file_name"

    const val EXTRA_REFERER = "extra_referer"
    const val EXTRA_COOKIE = "extra_cookie"
    const val EXTRA_USER_AGENT = "extra_user_agent"
    const val EXTRA_CANDIDATES_JSON = "extra_candidates_json"

    const val EXTRA_READER_HTML_PATH = "extra_reader_html_path"

    const val EXTRA_DOWNLOAD_ID = "extra_download_id"
    const val EXTRA_SUGGESTED_NAME = "extra_suggested_name"
    const val EXTRA_MIME_TYPE = "extra_mime_type"
    const val EXTRA_TARGET_SOURCE_KEY = "extra_target_source_key"
    const val EXTRA_TARGET_PATH = "extra_target_path"
    const val EXTRA_DOWNLOADS_JSON = "extra_downloads_json"
    const val EXTRA_INSTALL_AFTER = "extra_install_after"
}
