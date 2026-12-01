# Changelog do Pojarush_Test3

Tudo o que foi adicionado da 1.4.0 até a 2.0.0. Correções pequenas ficam de fora.

## 2.0.0

- Controles padrão Pojarush e Bedrock novos, com versões para tablet e o pacote de ícones Pojarush Test3 UI V1.0
- Editor de controles com desfazer, seções, seletor de ícones unificado (pesquisa, pastas, arrastar) e ícones por nome
- Cor do botão com intensidade, opacidade padrão de 80% (75% nos botões novos) e hotbar sempre ativa
- Teclado de ações maior, com fonte própria e ações repetidas por tick
- Captura do mouse também nos menus, com o cursor do launcher
- Conta Offline abre direto o campo de nome
- Paginação nos downloads
- Janela de doação dourada
- Shaders: `dimension.properties` do Iris (Mello), opções nos uniforms personalizados (Voralith), blend por buffer (água da IterationT) e texturas inteiras no `texture()`
- Sombras com shader pack: chunks carregados até 4 além da distância de renderização para os projetores
- README resumido; guias de mods, shaders e compilação em `docs/`

## 1.11.x

### 1.11.42 a 1.11.45
- Janela de doação
- Overlays CTM, inclusive com shader pack, e Fusion
- Visualizador de skin
- Sliders com -/+
- Sombras de shader pack e normais de face
- Suporte às shaders Photon (passe de luz do céu), Solas (portais do End, estágio de geometria) e IterationT (passes parciais)
- Rolagem com dois dedos, vsync no OpenGL e instalações sem duplicatas
- Stun Slam e tecla E segurada
- Changelog dentro do Release

### 1.11.28 a 1.11.41
- Changelog e aviso de atualização no launcher
- Tela de músicas com playlist aleatória e música dentro do jogo
- Corretor no teclado
- Mods .hmod do Horizon em WebAssembly: camadas de GUI, tick, mira, blocos e entidades
- Esquema de conteúdo `.hmod`
- API de mods nível 16
- Camadas sobre corpo CEM (rachaduras do golem) animadas junto com o corpo
- Blocos de mods com propriedades de estado próprias e ids legados padrão para shader packs sem `block.properties`
- Opção Posterize no Horizon (experimental) e variáveis de CEM por modelo

### 1.11.23 a 1.11.27
- Site Pojarush Mods
- Combinação de teclas
- Recursos OptiFine: CTM, emissivas, natural e random entities; CEM recarregável
- Céu personalizado OptiFine/FabricSkyboxes
- API de mods nível 13 (desenho no mundo, entidades) e nível 14 (inventário e mão secundária)
- Mods portados: Combat Hitboxes, PR Auto Totem (com contador no HUD e tempo anti-ban) e Keystrokes
- README em inglês

### 1.11.14 a 1.11.22
- Mod Menu no estilo Fabric, com pesquisa, filtros e duas colunas roláveis
- Shader Packs no estilo Iris
- Teclas dos mods em Controles e restaurar padrões
- Log por sessão
- Editor NBT
- Data do jogo (Natal/Halloween)
- Distância de renderização de até 2.000.000, limitada pela memória
- Escala de resolução do mundo a partir de 25%
- Desfoque em tempo real no vídeo e vidro líquido com desfoque na GPU
- Paleta RGB do launcher, com cores salvas
- Resource packs e shaders do Modrinth
- Compatibilidade com shader packs GLSL (Iris/OptiFine) no motor próprio, com uniforms de jogador
- Giroscópio
- CEM do OptiFine (.jem/.jpm, texturas e animações por expressões)
- API de modelos no estilo GeckoLib (geometria e animações Bedrock)
- API de mods níveis 9 a 12: HUD sempre visível e arrastável, lista de mods e shaders, manifesto com minecraft/license/icon/contact
- Mod Menu e Shaders (atalhos do Iris) como `.hmod`
- Ícones dos mods
- Arrasto do FPS com o mouse
- Troca de slot e ataque no mesmo tick (lança/dash)
- Música no menu e confirmação ao fechar o jogo
- Mods portados: 3D Skin Layers, Acv Cape
- Pojarush Lib 1.0.0, Zoom 2.2.3, FPS 1.1.5
- Beta do motor Starling 0.8.1, que abre `.hmod`, `.hnmod`, `.starling` e `.hshader` no app

### 1.11.0 a 1.11.13
- APKs de 64 e 32 bits e launcher mais leve
- Fonte própria em 3 modos e teclado pixel art
- Liquid glass
- Log único no estilo Minecraft
- Aviso de Vulkan
- Cabeça 3D e idiomas
- Teclado de texto, que sobe só até o campo focado
- Botão de menu que recolhe a barra lateral
- Partículas interativas
- Keep Clicking nos botões
- DNS SRV no Android
- Sliders nos mods, API de mods nível 8 retrocompatível e configs `.txt` únicas
- Info do aparelho nas logs
- Menu dividido em Minecraft e Launcher
- Mods Zoom e FPS com tradução

## 1.12.0
- Sistema de shaders OptiFine/Iris do Starling 0.7.8

## 1.10.x
- 1.10.0: novos controles, editor, cursor e HUD
- 1.10.1: seleção persistente e exportar/importar botão
- 1.10.2: alternância de mods e shaders
- 1.10.3: arrasto relativo e novos controles padrão
- 1.10.4: onboarding com wallpaper
- 1.10.6: teclado visual no editor e no menu rápido, galeria com histórico

## 1.9.0
- Controles padrão
- Pré-aquecimento do jogo
- Editor com fundo, opacidade e quebra de linha
- Botão de fechar
- Captura do mouse físico e teclado numérico
- Volume do wallpaper
- LOD em chunks, até 1M
- Contador de FPS como mod
- Aba Pacotes

## 1.8.0
- Mods WebAssembly
- Downloads pelo playhorizon.dev
- Capa de carregamento

## 1.7.0
- Suporte a ARM 32 bits
- Camadas de textura para GPUs pequenas
- LOD até 1M de blocos
- Acabamento do launcher

## 1.6.0
- Packs carregam no Android
- Atlas para GPUs pequenas
- Novos controles e opções do launcher

## 1.5.0 e 1.5.1
- Correções de resource packs, mods de conteúdo e processos antigos do jogo
- Mouse físico
- Renomear no editor de controles
- Interface do launcher redesenhada

## 1.4.0
- Lançamento inicial do Pojarush_Test3
- Formato próprio de assets e licença própria
