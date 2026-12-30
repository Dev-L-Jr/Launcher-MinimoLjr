# MinimoJr

Launcher Android nativo em Java, mínimo Android 10 (API 29), sem dependências de bibliotecas de terceiros.

## Compilar localmente

Requisitos: JDK 17, Android SDK (API 35) e Gradle 8.9+ compatível com Android Gradle Plugin 8.7.3.

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Compilar pelo GitHub Actions

Envie o conteúdo deste projeto para um repositório GitHub e execute o workflow **Build Android APK** na aba Actions. O APK ficará disponível nos artifacts da execução.

## Gestos

- Toque: abrir aplicativo.
- Pressionamento longo no painel: ocultar o relógio.
- Pressionamento de 2 segundos em área livre da tela inicial: configurações.
- Puxar para a esquerda (40% da largura): biblioteca.
- Na biblioteca: pesquisa no topo e índice alfabético à direita (toque ou arraste).
- Pressionamento longo em um app: janela com abrir e informações do app (Android).
- Na edição, toque em um slot para substituir ou limpar; pressione e arraste para mover.

## Observação

O tamanho de 120 foi implementado como 120dp para manter dimensões visuais consistentes entre densidades Android. O relógio segue o fuso horário do aparelho.

## Identidade visual

Paleta monocromática: tons de preto como fundos e superfícies, com branco nos detalhes, textos de destaque e contornos.

## Identificação Android

- Nome exibido: MinimoJr
- Application ID: `br.com.minimojr`
- Namespace: `br.com.minimojr`
- Android mínimo: 10 (API 29)
