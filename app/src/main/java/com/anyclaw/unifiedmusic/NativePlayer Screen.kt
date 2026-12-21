                        } else {
                            Icons.Default.PlayArrow
                        },
                        contentDescription = if (playing) "Пауза" else "Воспроизвести",
                        tint = Color(0xFF241438),
                        modifier = Modifier.size(43.dp)
                    )
                }
            }

            // Следующий трек
            IconButton(
                onClick = {
                    controller?.seekToNextMediaItem()
                },
                enabled = hasTrack
            ) {
                Icon(
                    Icons.Default.SkipNext,
                    contentDescription = "Следующий трек",
                    tint = Color.White,
                    modifier = Modifier.size(39.dp)
                )
            }

            // Повтор
            IconButton(
                onClick = {
                    controller?.repeatMode = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                },
                enabled = hasTrack
            ) {
                Icon(
                    imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) {
                        Icons.Default.RepeatOne
                    } else {
                        Icons.Default.Repeat
                    },
                    contentDescription = "Повтор",
                    tint = if (repeatMode == Player.REPEAT_MODE_OFF) {
                        PlayerSecondary
                    } else {
                        PlayerAccent
                    },
                    modifier = Modifier.size(25.dp)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // Регулировка громкости
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.VolumeDown,
                contentDescription = null,
                tint = PlayerSecondary
            )

            Slider(
                value = 
