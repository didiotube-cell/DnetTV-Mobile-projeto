# DnetTV v6.5 – versão celular (toque) + TV (D-pad)

Arquivos NOVOS
- app/src/main/java/br/com/streamhub/Device.kt          detecta TV x celular
- app/src/main/java/br/com/streamhub/EntryActivity.kt   porta de entrada (sem tela): TV -> MainActivity, celular -> MobileActivity
- app/src/main/java/br/com/streamhub/MobileActivity.kt  WebView + ponte (tela cheia/paisagem, brilho, download, compartilhar, Voltar)
- app/src/main/assets/mobile/index.html                 interface do celular (estilo Netflix)
- .github/workflows/jekyll-docker.yml                   gera o APK no GitHub Actions

Arquivos AJUSTADOS
- app/src/main/AndroidManifest.xml  (leanback required=false; launcher passa para EntryActivity; registra MobileActivity)
- app/proguard-rules.pro            (mantém os métodos da ponte JavaScript)

NÃO alterados: MainActivity, PlayerActivity, DetailActivity, ChannelsActivity e todo o restante da TV.
