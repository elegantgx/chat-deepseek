# R8 规则。默认规则（proguard-android-optimize.txt）和依赖自带的 consumer rules
# 已经覆盖大部分情况；这里只写「按名字查找」、R8 看不见引用关系的点。

# WebView 的 JS 桥：assets/mermaid/index.html 按名字调用 onEvent。
# AGP 自带的默认规则已经保留 @JavascriptInterface 方法，这里再显式写一遍，
# 避免以后换 AGP 版本时规则变化导致 Mermaid 静默失败。
-keepclassmembers class com.elegantgx.deepseek.render.mermaid.MermaidJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# JLaTeXMath 的 \newcommand / \renewcommand 在 MacroInfo 里用
# Class.forName("org.scilab.forge.jlatexmath.NewCommandMacro") +
# getDeclaredMethod("executeMacro") 调用；R8 会改类名和方法名。库内还有按类名
# 构造的 XML 解析路径，整库保留最稳；库本身只有几百 KB。
-keep class org.scilab.forge.jlatexmath.** { *; }

# 保留行号，Release 崩溃日志可以配合 mapping.txt retrace。
-keepattributes SourceFile,LineNumberTable
