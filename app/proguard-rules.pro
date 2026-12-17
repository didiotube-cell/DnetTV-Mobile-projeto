# ===== Dnet TV – regras do R8/ProGuard (release) =====

# Stack traces legíveis, sem expor o nome dos arquivos de origem
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# Modelos do app (listas, itens, histórico, ativação). O app lê/grava JSON "na mão" (org.json),
# mas manter os nomes dos campos evita surpresa se algum dia entrar Gson/Moshi/reflexão.
-keep class br.com.streamhub.Item { *; }
-keep class br.com.streamhub.Extra { *; }
-keep class br.com.streamhub.Episode { *; }
-keep class br.com.streamhub.SeriesData { *; }
-keep class br.com.streamhub.ListInfo { *; }
-keep class br.com.streamhub.Catalog { *; }
-keep class br.com.streamhub.Hist { *; }
-keep class br.com.streamhub.License$Entry { *; }
-keep class br.com.streamhub.License$Result { *; }
-keep class br.com.streamhub.Fresh { *; }

# Telas e serviço declarados no AndroidManifest (o AAPT já mantém, aqui só reforça)
-keep class br.com.streamhub.MainActivity { *; }
-keep class br.com.streamhub.SleepAccessibilityService { *; }
-keep class br.com.streamhub.App { *; }

# org.json é do Android (não entra no APK); HttpURLConnection também
-dontwarn org.json.**

# Rede: OkHttp / Okio (usados pelo Coil) e provedores TLS opcionais
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Media3 / ExoPlayer e Coil trazem as próprias regras (consumer rules); sem ajustes extras.

# Interface de celular: metodos chamados pelo JavaScript do WebView
-keepclassmembers class br.com.streamhub.MobileActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Google Cast: provedor de opcoes lido por nome (meta-data do AndroidManifest)
-keep class br.com.streamhub.CastOptionsProvider { *; }
