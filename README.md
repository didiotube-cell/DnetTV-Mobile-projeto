# Dnet TV

Player de listas IPTV feito **só para Android TV** (TV Box, Chromecast com Google TV, TVs com Android TV), com visual de catálogo e controle remoto. Sem cadastro e sem pagamento:
o usuário abre, adiciona a própria lista e assiste. O app **não traz canais nem conteúdo**.

## Listas aceitas
- **Xtream Codes**: servidor, usuário e senha (separa TV ao vivo, filmes e séries).
- **M3U/M3U8**: por link ou arquivo do aparelho.
- Várias listas salvas; trocar, renomear, remover e atualizar em Configurações.

## Versão 6.9 (celular: player mais rápido)
- **Canais**: a tela cheia usa o **mesmo player** da prévia (mesmo vídeo e mesma conexão, nada recarrega); ao minimizar, o mesmo player volta para a prévia ainda tocando.
- **Abertura mais rápida**: o hls.js agora vai dentro do app (antes vinha de um site externo), com ajustes de início rápido e pré-conexão com o servidor.
- **Filmes e séries**: carregamento antecipado do vídeo e tela de "carregando" com a logo enquanto o vídeo não começa.
- Removido o botão **Transmitir** (Google Cast) e as bibliotecas dele; a logo da Dnet TV ocupa o lugar no topo do player.

## Versão 5.0 (nova aba Canais)
- **Nova interface da TV Ao Vivo**: painel de categorias com ícones à esquerda (com "Favoritos" no fim), **Grade de canais** no centro (número, logo, programa no ar, barra de progresso, % e horário) e, à direita, **Preview em tempo real** com o painel **Detalhes**.
- Detalhes: nome e número do canal, programa no ar, selos de qualidade (do nome do canal e do vídeo real: resolução e FPS), cartão **A Seguir** e botões **Assistir em tela cheia**, **Favorito** (estrela) e **Guia de Programação**.
- Controle remoto: OK no canal mostra a prévia (ela só aparece ao apertar OK); OK de novo (ou o botão roxo) abre em tela cheia **sem recarregar** (o mesmo player da prévia é entregue ao player de tela cheia; com o anti-travas em nível reforçado o player é recriado). ▶ no canal vai para o botão Assistir; ◀ volta às categorias. Lupa ao lado de "Grade de canais" para buscar.

## Versão 3.4 (fluidez)
- **Retângulo parado**: o cartão aberto fica fixo na esquerda da fila e nunca fecha/abre ao trocar de capa. As capas vêm da direita (ou da esquerda) para dentro do retângulo e só então o banner abre.
- **Animação suave**: o layout muda uma única vez por toque e todo o movimento é por transformação (GPU), em vez de animar a largura quadro a quadro. Com a tecla segurada a animação encurta e o banner nem é decodificado até parar.
- **Mais leve**: sem animação de largura/rolagem por quadro, sem fade na borda do foco, uma view a menos por capa, fila com tamanho fixo. ▲ ▼ voltam para a capa que está no retângulo.

## Versão 3.3
- **Anti-travas do player** (canais, filmes e séries; já vem ligado): buffer maior com limite de memória, recomeço sozinho do ponto onde parou quando a conexão cai, decodificador reserva e, ao vivo, fica um pouco atrás do ao vivo sem acelerar.
- Se travar 3 vezes em 1 minuto (ou perder muitos quadros), o player se reforça sozinho (3 níveis: padrão, até 720p, até 480p quando o vídeo tem várias qualidades) e lembra o nível neste aparelho. Também dá para reforçar na hora em Opções > Anti-travas.
- Capas e banners vêm do TMDB; a imagem da lista só entra quando o TMDB não tem. Tela do título com banner do TMDB.
- Menu do topo só muda de aba ao apertar OK. Seletor das filas não pula mais para o topo/fundo.

## Versão 1.5 (Dnet TV)
- Nome do app **Dnet TV**, ícone e banner da Android TV em Full HD com a logo nova; a logo também aparece no canto direito do menu.
- Filas de capas (Início, Filmes e Séries): ◀ ▶ andam de capa em capa até o fim da fila, sem voltar para o começo, mesmo segurando o botão.
- Trailer limpo: sem título, sem ícone de pausa e sem setas de anterior/próximo (o player de assistir não mudou).
- O Início não mostra mais a fila "Canais ao vivo" (os canais continuam na aba Canais).
- Capas mais rápidas: pré-carga maior, banner das próximas capas buscado antes, a capa fica na tela até o banner chegar (sem quadro preto).

## Versão 1.4 (nova interface em português)
- Escolha de perfil em lista vertical (com lápis para editar e prévia do que o perfil estava vendo).
- Menu no topo (busca, Início, Séries, Filmes, Canais, Minha lista), destaque arredondado com Assistir / Mais informações.
- Cartão selecionado abre em paisagem com selos e prévia em vídeo; embaixo aparecem gênero e sinopse; a página rola para a fila selecionada.
- Fila "Top 10 em novidades" com números grandes; "Porque você assistiu ..."; "Continuar assistindo" com UMA entrada por filme e UMA por série.
- Tela do título: Assistir / Episódios e mais / Mais títulos como este / Minha lista, avaliação (👎 👍 ❤), elenco e trailer ao fundo.
- Episódios em lista com miniatura, barra vermelha de progresso e marca de assistido.
- Busca com teclado na tela e categorias (Comédias, Ação, Infantil, Terror, Documentários, Anime).

## Versão 1.3 (correções)
- Capas: downloads em paralelo, imagens do tamanho certo (TMDB) e banners em HD; o cartão aberto não dá mais zoom (usa o banner paisagem ou só a borda).
- Séries: episódios numa faixa só (o foco não pula mais para o botão Assistir); próximo episódio na ordem certa e "Pular para a Temporada N" no último episódio.
- Menu lateral não vai mais para Buscar sozinho; busca do início só de filmes e séries (canais têm busca própria na aba Canais).
- Canais abrem mais rápido (.ts primeiro, buffer menor) com opção Anti-travamento e reconexão automática.
- Foto do perfil por link.

## Versão 1.2
- Banner de destaque fixo no alto; o cartão selecionado se expande (como no catálogo de TV).
- Capas com cache grande e carregamento antecipado.
- Perfis ("Quem está assistindo?") com botão +; cada perfil é uma fonte (Xtream, M3U, arquivo ou P2P Binstream por link).
- Canais: grade com categorias, canais, prévia e programação; no canal ao vivo, OK abre a lista e ▲▼ trocam de canal.
- Player: ◀ ▶ = 10s, ▲ abre opções (qualidade, legendas, áudio, velocidade, proporção), próximo episódio, barra vermelha de progresso e marca de assistido.
- Trailer dentro do app (com som) e no fundo (sem som ou com som), em Configurações.

## Visual (versão 1.1)
- Barra lateral de ícones (Buscar, Início, Canais, Filmes, Séries, Minha lista, Configurações).
- Destaque grande que muda conforme o cartão selecionado; tela do título com botões (Assistir, Marcar como assistido, Favorito, Trailer) e abas (Episódios, Você também pode gostar, Extras).
- Configurações > **Fundo da tela do filme**: Banner (imagem) ou Trailer (toca sem som no fundo quando a lista Xtream traz o trailer do YouTube).

## Recursos
- Início com destaque, Continuar assistindo, Em alta/Recentes, Canais, Filmes e Séries; filas por categoria.
- Detalhes com sinopse, temporadas e episódios (Xtream) e guia de programação curto dos canais (Xtream).
- Busca, favoritos, histórico (continua de onde parou) e controle dos pais com PIN (esconde categorias adultas).
- Player com barra de progresso, legenda, troca de áudio, qualidade e proporção da imagem.
- Atualiza a lista sozinho ao abrir (mostra a salva na hora e atualiza em segundo plano).

## Como gerar o APK (GitHub)
1. Crie um repositório e envie **todo o conteúdo** desta pasta (inclusive `.github`).
2. Aba **Actions > Gerar APK > Run workflow** (ou rode a cada envio).
3. Baixe `launcher-apk` em Artifacts (uns 3 a 6 minutos). Para link direto, crie uma tag `v1.0`: o APK vai para Releases.

## Instalar
- **Android TV / TV Box**: app Downloader com o link do APK, ou `adb install app-release.apk`.

## Importante
- A senha da chave de assinatura (`streamhub.jks`) está no `app/build.gradle.kts`. Deixe o repositório **privado**.
- P2P Binstream: não está incluído (veja a conversa com o desenvolvedor).
