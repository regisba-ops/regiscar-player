# RegisCar Player (MP3 / USB / Memória Interna)

Player automotivo de músicas locais em código aberto (MP3, M4A, FLAC, WAV, OGG), feito sob medida para telas **1280×720** de centrais multimídia Android 10 (K4811 NWD / Lelong LE-6321) e integrado ao **[RegisCar Launcher](https://github.com/regisba-ops/regiscar-launcher)**.

## Recursos (v1.0.0)
- **Navegação por Pastas e Pendrive USB:** escaneia automaticamente `/sdcard/Music`, `/sdcard/Download`, `/sdcard/RegisCar/music` e volumes USB/SD montados (`/storage/*`, `/mnt/media_rw/*`).
- **Capa do Álbum e Metadados ID3:** exibe capa em destaque, título, artista e duração, e publica `MediaSession` para integração com o widget de áudio do RegisCar Launcher.
- **Controles Grandes para Dirigir:** `<<`, `▶/⏸`, `>>`, Aleatório, Repetir, SeekBar arrastável, Volume K4811 e atalho direto para **DSP / Equalizador**.
- **Troca Automática de Áudio K4811:** ativa automaticamente a fonte ARM (`source_id = 0`) ao iniciar a reprodução.
- **Atualizações OTA via GitHub:** botão **Atualizações** integrado direto no topo.

## Licença
Distribuído sob licença **[MIT](LICENSE)**.
