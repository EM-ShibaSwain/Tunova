// MusicRoomScreen.kt
// the Music Room page: create or join a room, then see who's in it, what's playing and what's next

package com.mochyy.mochymusic.ui.screens.room

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.musicroom.MusicRoom
import com.mochyy.mochymusic.musicroom.RoomCode
import com.mochyy.mochymusic.musicroom.RoomMember
import com.mochyy.mochymusic.musicroom.RoomState
import com.mochyy.mochymusic.ui.component.SubSettingsScaffold
import com.mochyy.mochymusic.ui.component.TopToaster

const val MusicRoomRoute = "music_room"

// music room isn't ready for everyone yet, so its page only says it's coming soon; set this to false to bring back creating and joining rooms
private const val MusicRoomComingSoon = true

@Composable
fun MusicRoomScreen(navController: NavController) {
    val context = LocalContext.current
    val state by MusicRoom.state.collectAsState()

    SubSettingsScaffold(
        title = stringResource(R.string.music_room_title),
        onBack = { navController.navigateUp() },
    ) {
        if (MusicRoomComingSoon) {
            ComingSoon()
        } else {
            when (val room = state) {
                RoomState.Idle -> Lobby(
                    onCreate = { MusicRoom.create(context) },
                    onJoin = { MusicRoom.join(context, it) },
                )
                RoomState.Connecting -> Busy(stringResource(R.string.music_room_connecting))
                is RoomState.Failed -> RoomCard {
                    Text(stringResource(room.message), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { MusicRoom.dismissError() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.music_room_ok))
                    }
                }
                is RoomState.InRoom -> InRoom(room)
            }
        }
        Spacer(Modifier.height(140.dp))
    }
}

// ---- while the feature isn't out yet ------------------------------------------------------------

@Composable
private fun ComingSoon() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = stringResource(R.string.music_room_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        RoomCard {
            Text(stringResource(R.string.music_room_coming_soon), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(R.string.music_room_coming_soon_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---- before a room: create one or type a code ---------------------------------------------------

@Composable
private fun Lobby(onCreate: () -> Unit, onJoin: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    val configured = MusicRoom.isConfigured

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = stringResource(R.string.music_room_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!configured) {
            RoomCard {
                Text(stringResource(R.string.music_room_not_set_up), style = MaterialTheme.typography.bodyMedium)
            }
        }

        RoomCard {
            CardTitle(stringResource(R.string.music_room_create), stringResource(R.string.music_room_create_desc))
            Button(onClick = onCreate, enabled = configured, modifier = Modifier.fillMaxWidth()) {
                ButtonIcon(R.drawable.add)
                Text(stringResource(R.string.music_room_create_button))
            }
        }

        RoomCard {
            CardTitle(stringResource(R.string.music_room_join), stringResource(R.string.music_room_join_desc))
            OutlinedTextField(
                value = code,
                onValueChange = { code = RoomCode.clean(it) },
                singleLine = true,
                label = { Text(stringResource(R.string.music_room_join_hint)) },
                placeholder = { Text("K7M2QX", style = codeStyle(22)) },
                textStyle = codeStyle(22),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { if (code.length == RoomCode.Length) onJoin(code) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { onJoin(code) },
                enabled = configured && code.length == RoomCode.Length,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ButtonIcon(R.drawable.group)
                Text(stringResource(R.string.music_room_join_button))
            }
        }
    }
}

// ---- in a room ------------------------------------------------------------------------------------

@Composable
private fun InRoom(room: RoomState.InRoom) {
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RoomCard {
            Text(
                text = stringResource(R.string.music_room_code_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = room.code, style = codeStyle(40))
            if (room.reconnecting) {
                Busy(stringResource(R.string.music_room_reconnecting))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { copyCode(context, room.code) }) {
                    ButtonIcon(R.drawable.content_copy)
                    Text(stringResource(R.string.music_room_copy))
                }
                OutlinedButton(onClick = { shareCode(context, room.code) }) {
                    ButtonIcon(R.drawable.share)
                    Text(stringResource(R.string.music_room_share))
                }
            }
        }

        if (room.detached) {
            RoomCard {
                Text(stringResource(R.string.music_room_detached), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { MusicRoom.rejoin() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.music_room_rejoin))
                }
            }
        }

        RoomCard {
            Text(
                text = stringResource(R.string.music_room_members, room.members.size, room.maxMembers),
                style = MaterialTheme.typography.titleMedium,
            )
            room.members.forEach { MemberRow(it, isYou = it.id == room.youId) }
            repeat((room.maxMembers - room.members.size).coerceAtLeast(0)) { EmptySeat() }
        }

        RoomCard {
            Text(
                text = stringResource(R.string.music_room_now_playing),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val song = room.nowPlaying
            if (song == null) {
                Text(
                    text = stringResource(if (room.isHost) R.string.music_room_nothing_playing_host else R.string.music_room_nothing_playing),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                SongRow(song, subtitle = artistsOf(song), large = true)
                if (room.canControl) Controls(playing = room.playing)
            }
        }

        if (room.isHost) {
            RoomCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.music_room_guests_control), style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = stringResource(R.string.music_room_guests_control_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = room.guestsCanControl, onCheckedChange = { MusicRoom.setGuestsCanControl(it) })
                }
            }
        }

        RoomCard {
            Text(stringResource(R.string.music_room_up_next), style = MaterialTheme.typography.titleMedium)
            if (room.upNext.isEmpty()) {
                Text(stringResource(R.string.music_room_queue_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                room.upNext.take(10).forEach { entry ->
                    val artists = artistsOf(entry.song)
                    val subtitle = entry.addedBy?.let { stringResource(R.string.music_room_added_by_line, artists, it) } ?: artists
                    SongRow(entry.song, subtitle = subtitle, large = false)
                }
            }
            Text(
                text = stringResource(R.string.music_room_queue_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedButton(onClick = { MusicRoom.leave() }, modifier = Modifier.fillMaxWidth()) {
            ButtonIcon(R.drawable.logout)
            Text(stringResource(R.string.music_room_leave))
        }
    }
}

@Composable
private fun Controls(playing: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { MusicRoom.control("previous") }) {
            Icon(painterResource(R.drawable.skip_previous), contentDescription = stringResource(R.string.music_room_previous))
        }
        Spacer(Modifier.width(12.dp))
        FilledIconButton(onClick = { MusicRoom.control(if (playing) "pause" else "play") }, modifier = Modifier.size(56.dp)) {
            Icon(
                painter = painterResource(if (playing) R.drawable.pause else R.drawable.play),
                contentDescription = stringResource(if (playing) R.string.music_room_pause else R.string.music_room_play),
            )
        }
        Spacer(Modifier.width(12.dp))
        IconButton(onClick = { MusicRoom.control("next") }) {
            Icon(painterResource(R.drawable.skip_next), contentDescription = stringResource(R.string.music_room_next))
        }
    }
}

@Composable
private fun MemberRow(member: RoomMember, isYou: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = member.name.take(1).uppercase(),
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = member.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (member.isHost) Tag(stringResource(R.string.music_room_host))
        if (isYou) Tag(stringResource(R.string.music_room_you))
    }
}

@Composable
private fun EmptySeat() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Text(
            text = stringResource(R.string.music_room_empty_seat),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SongRow(song: MediaMetadata, subtitle: String, large: Boolean) {
    val art = if (large) 56.dp else 44.dp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(art)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---- small pieces ---------------------------------------------------------------------------------

@Composable
private fun RoomCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun CardTitle(title: String, description: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Tag(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun ButtonIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
}

@Composable
private fun codeStyle(size: Int) = MaterialTheme.typography.headlineMedium.copy(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = size.sp,
    letterSpacing = (size / 4).sp,
)

private fun artistsOf(song: MediaMetadata) = song.artists.joinToString { it.name }

private fun copyCode(context: Context, code: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Music Room code", code))
    TopToaster.show(text = context.getString(R.string.music_room_copied), iconRes = R.drawable.content_copy)
}

private fun shareCode(context: Context, code: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, context.getString(R.string.music_room_share_text, code))
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
