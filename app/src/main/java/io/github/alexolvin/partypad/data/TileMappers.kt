package io.github.alexolvin.partypad.data

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor

/** Tile (domain) <-> TileEntity (Room) mappers. */

fun TileEntity.toDomain(): Tile = Tile(
    id = id,
    position = position,
    name = name,
    color = TileColor.fromKey(colorKey),
    photoPath = photoPath,
    audioUri = audioUri,
    audioDisplayName = audioDisplayName,
    audioDurationMs = audioDurationMs,
    startMs = startMs,
    endMs = endMs,
    photoTransform = PhotoTransform(photoScale, photoOffsetX, photoOffsetY),
    fadeInMs = fadeInMs,
    fadeOutMs = fadeOutMs,
    // UX7 §4: rows stored below the new −5.0 dB floor (older builds) are
    // clamped on read — the domain never sees an out-of-range gain.
    gainDbX10 = gainDbX10.coerceIn(Tunables.gainMinDbX10, Tunables.gainMaxDbX10),
    // UX12 §2: same read-time clamp as the gain — a hand-edited row outside
    // −12…+12 dB never reaches the domain (and the audio layer).
    eqDbX10 = listOf(
        eqBand0DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
        eqBand1DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
        eqBand2DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
        eqBand3DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
        eqBand4DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
        eqBand5DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
        eqBand6DbX10.coerceIn(Tunables.eqMinDbX10, Tunables.eqMaxDbX10),
    ),
    updatedAt = updatedAt,
)

fun Tile.toEntity(): TileEntity = TileEntity(
    id = id,
    position = position,
    name = name,
    colorKey = color.key,
    photoPath = photoPath,
    audioUri = audioUri,
    audioDisplayName = audioDisplayName,
    audioDurationMs = audioDurationMs,
    startMs = startMs,
    endMs = endMs,
    photoScale = photoTransform.scale,
    photoOffsetX = photoTransform.offsetX,
    photoOffsetY = photoTransform.offsetY,
    fadeInMs = fadeInMs,
    fadeOutMs = fadeOutMs,
    gainDbX10 = gainDbX10,
    // UX12 §2: the domain list is always exactly eqBandCount values (the editor
    // and the `.ppad` import pad/truncate to that length); index = band order.
    eqBand0DbX10 = eqDbX10.getOrElse(0) { Tunables.eqDefaultDbX10 },
    eqBand1DbX10 = eqDbX10.getOrElse(1) { Tunables.eqDefaultDbX10 },
    eqBand2DbX10 = eqDbX10.getOrElse(2) { Tunables.eqDefaultDbX10 },
    eqBand3DbX10 = eqDbX10.getOrElse(3) { Tunables.eqDefaultDbX10 },
    eqBand4DbX10 = eqDbX10.getOrElse(4) { Tunables.eqDefaultDbX10 },
    eqBand5DbX10 = eqDbX10.getOrElse(5) { Tunables.eqDefaultDbX10 },
    eqBand6DbX10 = eqDbX10.getOrElse(6) { Tunables.eqDefaultDbX10 },
    updatedAt = updatedAt,
)
