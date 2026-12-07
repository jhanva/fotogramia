# ADR-0010: FFmpeg solo si una prueba lo justifica

Estado: Aceptada, revisable tras la PoC 6. Fecha: 2026-12-07.

## Contexto

FFmpegKit está archivado. MediaCodec cubre H.264, HEVC y AAC. FFmpeg añade obligaciones de licencia y superficie de ataque.

## Decisión

No se incluye FFmpeg por defecto. Si la PoC 6 demuestra formatos de entrada imprescindibles no soportados, se compila FFmpeg LGPL con el NDK (sin `--enable-gpl` ni `--enable-nonfree`, enlace dinámico, decodificadores mínimos) cumpliendo ffmpeg.org/legal.html.

## Consecuencias

Seguimiento de CVE por versión si se adopta.
