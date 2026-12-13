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
    updatedAt = updatedAt,
)
