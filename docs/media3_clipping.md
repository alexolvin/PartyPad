# Media3 клиппинг аудио: гранулярность (предварительное исследование, до кода)

**Спецификация:** TZ §P4, «Предварительное исследование (до кода)».
**Media3:** `1.11.1` (`gradle/libs.versions.toml`: `media3 = "1.11.1"`,
`androidx.media3:media3-exoplayer` + `media3-common`). Исходники 1.11.1
проверены по official sources-jar (Google Maven); пути ниже — relative к
`androidx.media3`.
**Дата:** 2026-12-03 (до первой строки кода P4).

---

## Вердикт

**Клиппинг аудио в Media3 1.11.1 выполняется с гранулярностью Кадра КОДЕКА
(output buffer / access unit), а НЕ сэмпла — и на старте, и на конце отрезка.**

- **Старт:** рендер начинается с первого декодированного кадра, у которого
  PTS ≥ Start. Все кадры с PTS < Start отбрасываются целиком (decode-only).
  Кадр — атомарный: если его PTS < Start, весь кадр (включая сэмплы, лежащие
  после Start) теряется.
- **Конец:** рендер останавливается после последнего кадра, у которого PTS < End.
  Этот кадр воспроизводится целиком (вплоть до PTS + длительность_кадра, т.е.
  может перекрывать End до одной длительности кадра). Кадр с PTS ≥ End
  не читается (EOS).

Следствие: длительность воспроизведённого отрезка отличается от
`End − Start` на величину, ограниченную ~длительностью одного кадра кодека
(см. прогноз ниже). Порог `clip_tol_ms = 25` (criteria.yaml) гарантирован
**только для кодеков с длительностью кадра ≤ 25 мс**.

---

## Механизм клиппинга в Media3 1.11.1 (файлы/строки)

`ClippingConfiguration` (`MediaItem.ClippingConfiguration`) подключается через
`ClippingMediaSource` и оборачивает обычный `MediaPeriod` в
`ClippingMediaPeriod`, который:

- ограничивает таймлайн `[startUs, endUs]`;
- делегирует seek внутреннему периоду;
- оборачивает каждый `SampleStream` в `ClippingSampleStream`.

Ключевые места (paths relative к `androidx/media3`):

1. **Вход API.** `exoplayer/source/ClippingMediaSource.java:89`
   `Builder.setClippingConfiguration(...)`; период создаётся в
   `ClippingMediaSource.java:414-415` (`new ClippingMediaPeriod(...)`);
   обновление через `updateClipping` (`ClippingMediaSource.java:471,510`).

2. **Старт — делегирование seek.** `exoplayer/source/ClippingMediaPeriod.java:278`
   ```java
   public long seekToUs(long positionUs) {
     ...
     return enforceClippingRange(mediaPeriod.seekToUs(positionUs), startUs, endUs);
   }
   ```
   Внутренний период (для локального файла — `SingleSampleMediaPeriod` →
   `SampleQueue`) позиционируется на синх-кадре ≤ target (см. §Гранулярность
   seek). Декодер стартует с этого кадра.

3. **Старт — отбрасывание preroll на уровне кадров.**
   `exoplayer/mediacodec/MediaCodecRenderer.java` — решение «decode-only»
   принимается **по каждому выходному буферу (кадру)**:
   `MediaCodecRenderer.java:2314` `isDecodeOnlyOutputBuffer = ...` и
   `MediaCodecRenderer.java:2810-2830`:
   ```java
   private boolean isDecodeOnly(long startTimeUs, long frameTimeUs) {
     // Opus frames that precede the target position by more than seek-preroll should be skipped.
     return frameTimeUs < startTimeUs
         && (outputFormat == null
             || !Objects.equals(outputFormat.sampleMimeType, MimeTypes.AUDIO_OPUS)
             || !OpusUtil.needToDecodeOpusFrame(startTimeUs, frameTimeUs));
   }
   ```
   Для не-Opus аудио (AAC/MP3/FLAC/Vorbis/PCM) кадр decode-only (отбрасывается
   из рендера) **тогда и только тогда**, когда `frameTimeUs < startTimeUs`.
   Первый отрендеренный кадр = первый декодированный кадр с PTS ≥ Start.
   Сравнение идёт по **PTS кадра** (не по сэмплу) → кадовая гранулярность.

4. **Конец — EOS по кадру.** `exoplayer/source/ClippingMediaPeriod.java:447-452`
   (в `ClippingSampleStream.readData`):
   ```java
   if (endUs != C.TIME_END_OF_SOURCE
       && ((result == C.RESULT_BUFFER_READ && buffer.timeUs >= endUs)
           || (result == C.RESULT_NOTHING_READ
               && bufferedPositionUs == C.TIME_END_OF_SOURCE
               && !buffer.waitingForKeys))) {
     buffer.clear();
     buffer.setFlags(C.BUFFER_FLAG_END_OF_STREAM);
     sentEos = true;
     return C.RESULT_BUFFER_READ;
   }
   ```
   `buffer.timeUs` — PTS **входного кадра**. Кадр с PTS ≥ End превращается в
   EOS; последний отрендеренный кадр — тот, чей PTS < End, и он
   воспроизводится **целиком** (до своего конца). → кадовая гранулярность.
   Дополнительно `ClippingMediaPeriod.java:471` выставляет
   `FLAG_STRICT_DURATION` для конца.

5. **Особый случай Opus (seek-preroll).**
   `container/OpusUtil.java:35` `DEFAULT_SEEK_PRE_ROLL_SAMPLES = 3840`
   (= 80 мс при внутренней частоте Opus 48 кГц) и
   `container/OpusUtil.java:163` `needToDecodeOpusFrame(...)`: кадры Opus,
   предшествующие Start не более чем на seek-preroll, декодируются (look-ahead
   для декодера Opus). На точность старта Opus это накладывает отдельный
   эффект, отличающийся от прочих кодеков — требует подтверждения на устройстве.

### Гранулярность seek (внутренний период)
Для локального файла `SampleQueue` (`exoplayer/source/SampleQueue.java`)
позиционирует поток на синх-кадре ≤ target; при `startUs != 0`
`ClippingMediaPeriod.shouldKeepInitialDiscontinuity`
(`ClippingMediaPeriod.java`) поднимает начальный discontinuity +
`FLAG_HAS_PREROLL` (см. `ClippingSampleStream.getFlags`,
`ClippingMediaPeriod.java:469-476`), чтобы рендерер сбросился и прогнал
preroll в decode-only. Итог: декод стартует с кадра ≤ Start, а точный старт
рендера определяет `isDecodeOnly` (кадр ≥ Start).

---

## Размер кадра по форматам F1..F9 (замерено)

Размер кадра = samples/frame (замерено по пакетам `ffprobe -show_packets` /
`metaflac`; для PCM — сэмпл-точно). Длительность кадра `F = samples/frame ÷ sr`.

| F | Файл | Кодек | sr | samples/кадр | кадр, мс | ≤ 25 мс? |
|---|------|-------|----|-------------:|---------:|:--------:|
| F1 | `metro_44k16.flac` | FLAC (seektable) | 44100 | 4096 | **92.880** | ❌ |
| F2 | `metro_96k24.flac` | FLAC (seektable) | 96000 | 4096 | **42.667** | ❌ |
| F3 | `metro_44k16_noseek.flac` | FLAC (без seektable) | 44100 | 4096 | **92.880** | ❌ |
| F4 | `metro_vbr.mp3` | MP3 VBR (-V2) | 44100 | 1152 | **26.122** | ❌ (впритык) |
| F5 | `metro_cbr.mp3` | MP3 CBR 192k | 44100 | 1152 | **26.122** | ❌ (впритык) |
| F6 | `metro.m4a` | AAC-LC 192k | 44100 | 1024 | 23.215 | ✅ |
| F7 | `metro.ogg` | Vorbis q5 | 44100 | ~873 (Ogg-пакет, VBR) | ~19.805 | ✅* |
| F8 | `metro.opus` | Opus 128k | 48000 | 960 | 20.000 | ✅ (+ preroll 80 мс) |
| F9 | `metro.wav` | PCM 16-bit | 44100 | 1 (сэмпл) | ~0.023 | ✅ (сэмпл-точно) |

\* Для Vorbis `~873` — размер Ogg-**пакета** (VBR). Гранулярность выходного
буфера MediaCodec-декодера Vorbis может отличаться от размера пакета (Vorbis
«блок» = 2048/4096 сэмплов). Требует подтверждения на устройстве.

---

## Прогноз T-P4-1 (длительность отрезка 0:10.5 → 0:20.5, порог ±25 мс)

Модель: кадры на равномерной сетке `PTS = k·F` от t=0 (файлы закодированы
от 0). Первый отрендеренный кадр `S = min{ k·F ≥ 10500 мс }`; последний
отрендеренный кадр — `max{ k·F < 20500 мс }`, воспроизводится до `+F`.
Измеренная длительность = `(E + F) − S`. **Прогноз (не замер), требует
подтверждения на устройстве.**

| F | S, мс | конец последнего кадра, мс | meas, мс | err, мс | ≤ 25 мс? |
|---|------:|---:|------:|--------:|:--------:|
| F1 | 10588.299 | 20526.440 | 9938.141 | **−61.859** | ❌ FAIL |
| F2 | 10538.667 | 20522.667 | 9984.000 | −16.000 | ✅ (хрупко) |
| F3 | 10588.299 | 20526.440 | 9938.141 | **−61.859** | ❌ FAIL |
| F4 | 10501.224 | 20506.122 | 10004.898 | +4.898 | ✅ (хрупко) |
| F5 | 10501.224 | 20506.122 | 10004.898 | +4.898 | ✅ (хрупко) |
| F6 | 10518.639 | 20503.220 | 9984.580 | −15.420 | ✅ |
| F7 | 10511.633 | 20508.571 | 9996.939 | −3.061 | ✅ (оценка) |
| F8 | 10500.000 | 20500.000 | 10000.000 | +0.000 | ✅ (Opus-путь) |
| F9 | ~10500.000 | ~20500.000 | ~10000.000 | ~0 | ✅ (сэмпл-точно) |

**Прогноз: T-P4-1 FAIL для F1 и F3 (FLAC 44.1 кГц, ~−62 мс); F2/F4/F5
хрупки (размер кадра > 25 мс, этот конкретный клип проходит, но иные клипы —
нет); F6/F7/F8/F9 проходят.**

## Прогноз T-P4-3 (F3, Start 1:40.0 = 100.0 с, «щелчок на 0.000 с ± 25 мс»)

FLAC-кадр 44.1 кГц = 92.880 мс. Первый отрендеренный кадр ≥ 100.0 с =
кадр 1077 (PTS ≈ 100033.6 мс, т.е. старт клипа на ~33.6 мс позже 100.0 с).
Щелчок ровно на 100.0 с лежит в кадре 1076 (PTS ≈ 99940.7 мс < 100.0 с) →
**целиком отбрасывается**. Первый слышимый щелчок — на 101.0 с =
**~966 мс** в клипе. Прогноз: T-P4-3 FAIL (ожидалось 0.000 с ± 25 мс).

---

## Следствие: условие STOP (TZ §P4)

> «Если T-P4-1/2/3 не проходят из-за кадровой гранулярности Media3 — STOP:
> таблица ошибок по форматам + ссылка на docs/media3_clipping.md.
> Расширять допуск запрещено.»

По прогнозу кадовая гранулярность (не сэмпл) ведёт к:
- **F1, F3 (FLAC 44.1 кГц)** — T-P4-1 FAIL (~−62 мс), T-P4-3 (F3) FAIL (~966 мс).
- **F2 (FLAC 96 кГц), F4/F5 (MP3)** — размер кадра > 25 мс: конкретный
  T-P4-1-клип проходит, но порог не гарантирован для других Start/End
  (и для T-P4-2 «первый щелчок на 0.500 с» — щелчок может попасть в
  отброшенный кадр).
- **F6/F7/F8/F9** — размер кадра ≤ 25 мс: порог гарантирован
  (F7/F8 — с оговоркой подтвердить на устройстве).

**Если on-device T-P4-1 подтверждает прогноз для F1/F3 (и/или T-P4-3) —
переходим в STOP с таблицей ошибок по форматам (выше), не расширяя `clip_tol_ms`.**

---

## Оговорки
1. Прогноз построен на модели равномерной сетки кадров `k·F` от t=0.
   Для VBR (MP3 — нет, 1152 фикс; Ogg — да, ~873/пакет) сетка неоднородна:
   точные значения берутся из on-device захвата WAV (`DebugPcmCapture`).
2. **Vorbis (F7):** 873 — размер Ogg-пакета; выходной буфер декодера может
   быть другой (Vorbis-блок 2048/4096). Подтвердить на устройстве.
3. **Opus (F8):** отдельный путь seek-preroll (80 мс look-ahead,
   `OpusUtil.needToDecodeOpusFrame`); точное смещение старта — on-device.
4. Итоговый арбитр — реальный on-device T-P4-1 (захват WAV, анализ на хосте);
   данная таблица — предсказание до кода, как требует TZ.

## Следующий шаг
Реализовать `PlayerFactory` / `PlaybackEngine` (машина состояний + пул из 2
плееров) с `ClippingConfiguration`, затем прогнать T-P4-1 on-device. Если
кадовая гранулярность даёт ошибки выше порога для F1/F3 (и/или T-P4-3) —
STOP с этой таблицей.
