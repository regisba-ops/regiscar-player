# RegisCar Player (MP3 / USB / Memória Interna)

Player automotivo de músicas locais em código aberto (MP3, M4A, FLAC, WAV, OGG), feito sob medida para telas **1280×720** de centrais multimídia Android 10 (K4811 NWD / Lelong LE-6321) e integrado ao **[RegisCar Launcher](https://github.com/regisba-ops/regiscar-launcher)**.

## Recursos (v1.2.0)
- **Busca Automática de Capas e Fotos de Artistas na Internet:** busca automaticamente a capa oficial do álbum ou foto do artista (iTunes HD + Deezer + Bing) ao tocar cada música **ou** previamente em lote pelo botão **`Baixar Capas`** (cache salvo em `/sdcard/RegisCar/covers/`). Também permite tocar na capa grande para escolher outra imagem online.
- **Reprodução em Segundo Plano + Integração ao Vivo com o RegisCar Launcher:** a música continua tocando ao voltar para a tela inicial e exibe faixa, artista/pasta e capa ao vivo no cartão central do launcher.
- **Navegação por Pastas e Pendrive USB:** escaneia automaticamente `/sdcard/Music`, `/sdcard/Download`, `/sdcard/RegisCar/music` e volumes USB/SD montados (`/storage/*`, `/mnt/media_rw/*`).
- **Controles Grandes para Dirigir:** `<<`, `▶/⏸`, `>>`, Aleatório, Repetir, SeekBar arrastável, Volume K4811 e atalho direto para **DSP / Equalizador**.
- **Troca Automática de Áudio K4811:** ativa automaticamente a fonte ARM (`source_id = 0`) ao iniciar a reprodução.
- **Atualizações OTA via GitHub:** botão **Atualizações** integrado direto no topo.

## Licença
Distribuído sob licença **[MIT](LICENSE)**.
