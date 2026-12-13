package com.github.gbandszxc.lunariafiles.browser.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebReadabilityExtractorTest {

    @Test
    fun `extracts noisy chinese article and strips header nav ads sidebar comments and scripts`() {
        val html = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
                <meta charset="utf-8" />
                <meta property="og:site_name" content="星辰周刊" />
                <meta name="author" content="林汐" />
                <title>深度长文：电视大屏交互设计 - 星辰周刊</title>
                <style>.banner { display: block; }</style>
            </head>
            <body>
                <header class="site-header">
                    <h1>星辰周刊</h1>
                    <a href="/login">登录账号</a>
                </header>
                <nav class="top-nav">
                    <a href="/">首页</a>
                    <a href="/tech">科技</a>
                    <a href="/design">设计</a>
                </nav>
                <div class="page-wrapper">
                    <aside class="sidebar">
                        <h3>热门排行</h3>
                        <ul>
                            <li><a href="/hot1">热榜文章一</a></li>
                            <li><a href="/hot2">热榜文章二</a></li>
                        </ul>
                    </aside>
                    <div class="ad-banner">限时推广广告：立即开通会员享受折扣！</div>
                    <article>
                        <h1>深度长文：电视大屏交互设计</h1>
                        <p>客厅电视与桌面显示器截然不同，三米外的沙发观影距离要求界面具备清晰的空间层次与克制的视觉噪点。</p>
                        <p>遥控器方向键是最稳定的核心输入路径，每一次焦点移动都应当可预期，避免在跨区域跳转时丢失焦点。</p>
                        <p>在长文本阅读场景下，双页仿纸书排版配合柔和纸色与适当的行距，可以显著减轻大屏高亮度带来的阅读疲劳。</p>
                    </article>
                    <div class="comments">
                        <p>网友评论：写得不错，期待后续章节更新！</p>
                        <p>网友评论：广告能不能少一点。</p>
                    </div>
                </div>
                <script>
                    window.__AD_CONFIG__ = { enabled: true };
                    console.log("tracking noise");
                </script>
            </body>
            </html>
        """.trimIndent()

        val article = WebReadabilityExtractor.extract(
            html = html,
            baseUrl = "https://example.com/articles/tv-ux",
            fallbackTitle = "默认标题",
        )

        assertEquals("深度长文：电视大屏交互设计", article.title)
        assertEquals("林汐", article.byline)
        assertEquals("星辰周刊", article.siteName)
        assertEquals("https://example.com/articles/tv-ux", article.sourceUrl)
        assertEquals(
            listOf(
                "客厅电视与桌面显示器截然不同，三米外的沙发观影距离要求界面具备清晰的空间层次与克制的视觉噪点。",
                "遥控器方向键是最稳定的核心输入路径，每一次焦点移动都应当可预期，避免在跨区域跳转时丢失焦点。",
                "在长文本阅读场景下，双页仿纸书排版配合柔和纸色与适当的行距，可以显著减轻大屏高亮度带来的阅读疲劳。",
            ),
            article.paragraphs,
        )

        val expectedPlainText = buildString {
            appendLine("深度长文：电视大屏交互设计")
            appendLine("林汐 · 星辰周刊")
            appendLine()
            appendLine("客厅电视与桌面显示器截然不同，三米外的沙发观影距离要求界面具备清晰的空间层次与克制的视觉噪点。")
            appendLine()
            appendLine("遥控器方向键是最稳定的核心输入路径，每一次焦点移动都应当可预期，避免在跨区域跳转时丢失焦点。")
            appendLine()
            append("在长文本阅读场景下，双页仿纸书排版配合柔和纸色与适当的行距，可以显著减轻大屏高亮度带来的阅读疲劳。")
        }
        assertEquals(expectedPlainText, article.plainText)

        for (noise in listOf("登录账号", "热榜文章一", "限时推广广告", "网友评论", "tracking noise", "window.__AD_CONFIG__")) {
            assertFalse(article.plainText.contains(noise), "Unexpected noise kept in plainText: $noise")
        }
    }

    @Test
    fun `extracts english blog post without article tag and rejects high link density blocks`() {
        val html = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta property="og:title" content="Designing Optical Glass Interfaces for Living Rooms" />
                <title>Designing Optical Glass Interfaces for Living Rooms | Engineering Blog</title>
            </head>
            <body>
                <div class="layout-root">
                    <div class="link-directory">
                        <p>
                            <a href="/a">Archive 2024</a> ·
                            <a href="/b">Archive 2025</a> ·
                            <a href="/c">Design Tokens</a> ·
                            <a href="/d">Typography</a> ·
                            <a href="/e">Motion Curves</a> ·
                            <a href="/f">Remote Controls</a>
                        </p>
                    </div>
                    <div id="post-content">
                        <h2>Why Depth Matters on Large Screens</h2>
                        <p>Living room interfaces compete with ambient light and physical distance, so subtle translucent panels help separate controls from content without boxing every item in heavy borders.</p>
                        <p>By preserving clean margins, consistent focal highlights, and predictable navigation, readers can focus on long-form writing with zero visual clutter.</p>
                        <blockquote>Good television software feels calm from across the room, yet responds crisply to every directional key press.</blockquote>
                    </div>
                    <div class="promo-box-extra">
                        <a href="/newsletter">Subscribe</a>
                        <a href="/rss">RSS Feed</a>
                        <a href="/jobs">Careers</a>
                    </div>
                </div>
            </body>
            </html>
        """.trimIndent()

        val article = WebReadabilityExtractor.extract(
            html = html,
            baseUrl = "https://blog.example.org/optical-glass",
        )

        assertEquals("Designing Optical Glass Interfaces for Living Rooms", article.title)
        assertEquals(
            listOf(
                "Why Depth Matters on Large Screens",
                "Living room interfaces compete with ambient light and physical distance, so subtle translucent panels help separate controls from content without boxing every item in heavy borders.",
                "By preserving clean margins, consistent focal highlights, and predictable navigation, readers can focus on long-form writing with zero visual clutter.",
                "Good television software feels calm from across the room, yet responds crisply to every directional key press.",
            ),
            article.paragraphs,
        )
        assertFalse(article.plainText.contains("Archive 2024"))
        assertFalse(article.plainText.contains("RSS Feed"))
    }

    @Test
    fun `preserves article wrapped inside ancestor with negative keyword class`() {
        val html = """
            <html>
            <head><title>章节正文 _ 小说站</title></head>
            <body>
                <div class="header-shell-with-sidebar">
                    <main>
                        <p>夜色沉入山谷，远处的灯火沿着石阶一盏盏亮起，风声穿过松林带来微凉的潮意。</p>
                        <p>夜色沉入山谷，远处的灯火沿着石阶一盏盏亮起，风声穿过松林带来微凉的潮意。</p>
                        <p>他推开木门，案几上的油灯照亮了摊开的旧书卷，纸页间仍留着淡淡墨香。</p>
                    </main>
                </div>
            </body>
            </html>
        """.trimIndent()

        val article = WebReadabilityExtractor.extract(html)

        assertEquals("章节正文", article.title)
        assertEquals(
            listOf(
                "夜色沉入山谷，远处的灯火沿着石阶一盏盏亮起，风声穿过松林带来微凉的潮意。",
                "他推开木门，案几上的油灯照亮了摊开的旧书卷，纸页间仍留着淡淡墨香。",
            ),
            article.paragraphs,
        )
    }

    @Test
    fun `falls back gracefully on empty or script-only html`() {
        val emptyResult = WebReadabilityExtractor.extract(
            html = "",
            baseUrl = "https://example.com/empty",
            fallbackTitle = "空白页",
        )
        assertEquals("空白页", emptyResult.title)
        assertTrue(emptyResult.paragraphs.isEmpty())
        assertEquals("空白页", emptyResult.plainText)

        val scriptOnlyHtml = """
            <html>
            <head><title></title></head>
            <body>
                <script>window.boot = () => "ignored";</script>
                <noscript>Enable JavaScript</noscript>
                <style>body { background: #000; }</style>
            </body>
            </html>
        """.trimIndent()

        val scriptOnlyResult = WebReadabilityExtractor.extract(
            html = scriptOnlyHtml,
            baseUrl = "https://example.com/spa",
            fallbackTitle = "仅脚本页面",
        )
        assertEquals("仅脚本页面", scriptOnlyResult.title)
        assertTrue(scriptOnlyResult.paragraphs.isEmpty())
        assertFalse(scriptOnlyResult.plainText.contains("ignored"))
        assertFalse(scriptOnlyResult.plainText.contains("Enable JavaScript"))
    }
}
