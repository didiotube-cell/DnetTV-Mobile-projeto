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


## v6.8 – conta na nuvem no celular
- O celular agora tem **Entrar / Criar conta** (e-mail e senha, a mesma conta Firebase da TV).
  Onde: tela "Quem está assistindo?" (botão ☁ Entrar/Conta), tela inicial sem perfis ("Entrar com minha conta") e menu do perfil (avatar no topo → "Conta na nuvem").
- Sincroniza perfis, Minha lista, Continuar assistindo e avaliações entre celulares (envia ~15 s depois de uma mudança, ao sair do app e ao voltar para ele).
- "Importar perfis da TV": traz os perfis Xtream/M3U que a TV salvou na mesma conta (só leitura, não altera nada da TV). Em conta nova sem perfis no celular isso é feito sozinho.
- Os dados do celular ficam no campo `mobile` do documento `users/{uid}` (a TV continua usando `data`).
  Por isso o envio da TV (Cloud.kt) passou a usar `updateMask`: ele só mexe em data/updatedAt/email e nunca apaga o campo `mobile`.
- Arquivos alterados: assets/mobile/index.html, MobileActivity.kt (passa a chave/ID do Firebase e avisa o HTML ao pausar/voltar), Cloud.kt (updateMask), app/build.gradle.kts (6.8 / 61).
- As chaves continuam sendo as de Cloud.kt (FIREBASE_API_KEY / FIREBASE_PROJECT_ID). Regras do Firestore: as mesmas da TV (users/{uid}, só o dono lê e grava).


## Animação de carregamento + nova aba Canais
- Abertura do app e telas "Verificando licença" / "Carregando lista" agora mostram a logo Dnet TV animada (brilho pulsando, reflexo passando e barra de carregamento). Só mexe em assets/mobile/index.html.
- Aba Canais refeita no modelo novo: player ao vivo no topo (AO VIVO, nome do canal, estrela de favorito, mudo e tela cheia), categorias com ícones à esquerda (Favoritos primeiro) e grade de canais em 2 colunas com programa atual, barra de progresso, % e "Próximo". Toque num canal para trocar no preview; toque de novo (ou no botão de tela cheia) para abrir em tela cheia.

## Correções: excluir perfil e sincronizar "Continuar assistindo"
- Excluir perfil não funcionava porque o confirm() do navegador não abre no WebView do app; agora usa um diálogo próprio (e os avisos de formulário viram toast). O perfil da ativação ("Principal") não pode ser excluído, só editado.
- O perfil da ativação (id lic) não entrava na sincronização, então o histórico, a Minha lista e as avaliações dele nunca iam para a conta. Agora vão, identificados pelo usuário/servidor da lista, e aparecem em qualquer aparelho com a mesma lista.


## v7.0 – interface nova (Início, Novidades, Busca, Minha Lista)
Visual refeito conforme a imagem de referência (preto com dourado, cartões com borda dourada, botões creme).
- **Barra de baixo:** Início, Novidades, Busca, Minha Lista (Downloads agora fica dentro de Minha Lista e no ícone ⬇ do Início).
- **Início:** logo + lupa + ⬇, chips Séries/Filmes/Canais, destaque grande com Assistir e Minha Lista, Continuar Assistindo (cartões com ▶ e barra vermelha), Top 10 com números grandes (ordenado pela nota da lista), fileiras por categoria. O cabeçalho fica sólido ao rolar.
- **Novidades (nova):** chips Em breve / Mais assistidos / Próximas estreias com dados do TMDB (lançamentos no Brasil, em alta na semana, séries por estrear). Cartão de destaque com trailer (abre no YouTube), Lembrar-me (avisa ao abrir o app na data da estreia; sino da Minha Lista lista os lembretes), Compartilhar e fileira Sneak-peeks. Se o título existir na sua lista aparece "Assistir" no lugar de "Lembrar-me".
- **Busca:** campo com microfone (reconhecimento de voz do Android, pt-BR), "Séries e Filmes Mais Buscados" (em alta no TMDB que existem na sua lista) e Categorias coloridas que filtram a lista.
- **Minha Lista:** nome do perfil (toca para trocar), sino de lembretes, engrenagem (menu do perfil/conta), cartão de Downloads com quantidade, GB e barra, curtidos, Minha lista, Canais favoritos, Continuar de onde parou e Downloads rápidos.
- Arquivos: assets/mobile/index.html, MobileActivity.kt (ponte `voice()` + retorno do microfone), app/build.gradle.kts (7.0 / 63). Aba Canais, conta na nuvem e carregamento com a logo ficaram como estavam.
