<p align="center">
  <img src="assets/logo-radio-z.png" alt="Logo da Rádio Z 98.6 FM" width="220">
</p>

# Rádio Z 98.6 FM: Frequência Verde

Uma semi-rádio personalizada para Android. Você ouve só as músicas que gosta, na sua playlist do Spotify, e entre os blocos entra a **Lune**, a locutora da estação, com hora, tempo, curiosidades e companhia, como numa rádio de verdade. Sem anúncios, sem música que você não escolheu e sem custo por uso.

Projeto pessoal de Wilson Camilo Costa, nascido de uma ideia simples: e se a rádio tocasse só o que eu gosto, mas ainda parecesse rádio?

## O problema

Playlist é ótima para escolher música, mas é silenciosa entre uma faixa e outra. Rádio tem companhia, vinheta, hora certa e surpresa, mas toca o que a emissora quer e interrompe com propaganda. A Rádio Z junta os dois lados: o repertório é 100% seu, a experiência entre as músicas é de rádio.

## Como funciona

1. Você dá play na sua playlist no Spotify, no próprio aparelho.
2. A Rádio Z acompanha a reprodução pela sessão de mídia do Android, com um serviço em primeiro plano que funciona com a tela bloqueada, pensado para treino e bolso.
3. No fim do bloco, ela faz um fade curto no rabo da última música, pausa antes da próxima começar, a Lune entra sobre um fundo musical de rock clássico e, só depois da fala, a próxima música entra limpa. Nada de locução por cima da introdução.
4. A frequência das intervenções é configurável: a cada 1, 2, 3 ou 5 músicas.

### A Lune

Locutora de voz feminina suave, consciente do horário: ela não fala como madrugada ao meio-dia. O repertório tem centenas de clipes embutidos no app, organizados por categoria:

- Hora certa em formatos variados, sempre no feminino, como manda a locução em português.
- Tempo da cidade com cache de 45 minutos, via API pública gratuita.
- Curiosidades de rock e dos interesses do ouvinte.
- Companhia por período do dia, frases, aberturas, voltas e identificações da estação.
- Sem horóscopo pré-gravado nem "neste dia no rock" sorteado: quadro que afirma algo sobre hoje só entra com dado de hoje. Offline, a Lune troca por companhia e curiosidades.
- Seis fundos musicais no clima de rádio de rock clássico, sorteados sem repetir em sequência.

### Anti-repetição

Cada categoria de fala funciona como um saco embaralhado sem reposição, persistido no aparelho. Nenhuma curiosidade ou companhia repete enquanto houver fala inédita na categoria, inclusive entre sessões e reinícios do app. Ao esvaziar, o saco é reembaralhado evitando começar pela última fala ouvida. Na prática, semanas de treino sem ouvir a mesma curiosidade duas vezes.

## Decisões técnicas

- **Núcleo local e offline.** Sem servidor, sem IA em tempo de execução, sem TTS robótico e sem custo por uso. As falas da Lune são clipes de áudio embutidos, gerados previamente numa única voz. A única consulta online é o tempo, numa API pública gratuita com cache.
- **Controle pelo Android, não por API do Spotify.** O app usa a sessão de mídia do sistema e o acesso a notificações para enxergar e controlar a reprodução no aparelho. Isso dispensa token, login e chave de API, e funciona com a playlist que já está tocando.
- **A virada é o produto.** O detalhe mais trabalhado é o timing: preparar a intervenção antes do fim da faixa, pausar ainda no rabo da música atual e só dar play depois da fala. Faixas curtas e crossfade do Spotify têm tratamento próprio para a Lune nunca pausar o começo da música seguinte.
- **Android nativo enxuto.** Java puro, três classes principais, sem framework pesado. Build manual com `aapt2`, `javac`, `d8`, `zipalign` e `apksigner`, sem Gradle, o que mantém o projeto transparente e fácil de auditar.
- **Privacidade por desenho.** Nenhum dado sai do aparelho além da consulta de tempo. Sem analytics, sem rastreador, sem conta.

## Stack

- Android nativo em Java, minSdk 26, targetSdk 34
- Serviço em primeiro plano e `MediaSession` do Android
- `SharedPreferences` para o estado anti-repetição
- Open-Meteo para o tempo, com cache local
- Build manual com Android SDK build-tools 34 e JDK 17

## Estrutura

```text
app/src/main/
  AndroidManifest.xml
  java/com/radioz/app/
    MainActivity.java    tela da estação, mostrador 98.6 e controles
    RadioService.java    serviço, virada entre blocos e grade da Lune
    MediaListener.java   acesso à sessão de mídia do Spotify
  res/                   ícones e recursos visuais
  assets/voice/          clipes da Lune e fundos musicais
build.sh                 build manual completo
```

## Como compilar

Pré-requisitos: JDK 17 e Android SDK com platform 34 e build-tools 34. O script espera a toolchain em `~/workspace/android-toolchain`; ajuste os caminhos no topo do `build.sh` para o seu ambiente.

A chave de assinatura original não faz parte deste repositório, como deve ser. Para compilar a sua versão, gere a sua própria keystore e informe as senhas por variável de ambiente:

```bash
export KEYSTORE_PASS="senha-da-sua-keystore"
export KEY_PASS="senha-da-sua-chave"
./build.sh
```

Se a keystore não existir, o script gera uma nova com essas senhas. O APK resultante é assinado com a sua chave, então ele não instala por cima de uma versão assinada com outra chave. Para uso próprio, isso é o comportamento esperado.

## Uso

1. Instale o APK e libere o acesso a notificações, que é o que permite enxergar a sessão do Spotify.
2. Dê play na sua playlist no Spotify. A experiência completa pede Spotify Premium.
3. Volte à Rádio Z, escolha a frequência das intervenções e ligue a estação.

## Estado do projeto

Uso pessoal, em evolução contínua a partir do uso real em treino. A grade atual é local e offline; quadros que exigiriam conteúdo novo todo dia, como notícias faladas, ficam para uma eventual camada com backend, sempre com chave no servidor e nunca dentro do APK.
