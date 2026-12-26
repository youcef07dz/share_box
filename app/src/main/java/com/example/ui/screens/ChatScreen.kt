package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.transfer.model.ChatPacket
import com.example.transfer.model.PeerEndpoint
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldTertiary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatScreen(
    pairedPeers: List<PeerEndpoint>,
    selectedPeerId: String?,
    allMessages: List<ChatPacket>,
    onSelectPeer: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onAttachFile: () -> Unit,
    onGoToPair: () -> Unit,
) {
    val activePeer = pairedPeers.firstOrNull { it.deviceId == selectedPeerId } ?: pairedPeers.firstOrNull()
    val peerMessages = remember(allMessages, activePeer?.deviceId) {
        if (activePeer == null) emptyList()
        else allMessages.filter { it.peerId == activePeer.deviceId }
    }
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LaunchedEffect(peerMessages.size) {
        if (peerMessages.isNotEmpty()) {
            listState.animateScrollToItem(peerMessages.lastIndex)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            SectionHeader(
                title = "Device Chat",
                subtitle = "Direct local socket channel (no internet required)",
                trailing = {
                    if (activePeer != null) {
                        StatusPill(
                            label = if (activePeer.connected) "LIVE LINK" else "OFFLINE",
                            active = activePeer.connected,
                            warning = !activePeer.connected,
                        )
                    }
                },
            )

            if (pairedPeers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(pairedPeers, key = { it.deviceId }) { peer ->
                        FilterChip(
                            selected = peer.deviceId == activePeer?.deviceId,
                            onClick = { onSelectPeer(peer.deviceId) },
                            label = { Text(peer.deviceName) },
                        )
                    }
                }
            }

            if (activePeer == null) {
                Spacer(Modifier.height(20.dp))
                EmptyStateCard(
                    icon = Icons.AutoMirrored.Rounded.Chat,
                    title = "No paired devices yet",
                    body = "Pair two devices using QR code or direct IP to exchange instant offline messages over Wi-Fi Direct, Hotspot, USB, or Bluetooth.",
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onGoToPair,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_go_pair_button"),
                ) {
                    Text("Open QR Pairing")
                }
                return@Column
            }

            if (!activePeer.connected) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = "${activePeer.deviceName} is currently offline on local link. Messages save locally and send when connected.",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberWarning,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (peerMessages.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.AutoMirrored.Rounded.Chat,
                            title = "Start chatting with ${activePeer.deviceName}",
                            body = "Send coordinates, filenames, or OBB install notes directly over your active transport.",
                        )
                    }
                } else {
                    items(peerMessages, key = { it.messageId }) { msg ->
                        ChatBubble(msg = msg, timeLabel = timeFormatter.format(Date(msg.timestampMs)))
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Composer bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onAttachFile,
                        modifier = Modifier.testTag("chat_attach_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AttachFile,
                            contentDescription = "Attach file to send",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Message ${activePeer.deviceName}…") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_message_input"),
                    )
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = {
                            if (draft.isNotBlank()) {
                                onSendMessage(draft)
                                draft = ""
                            }
                        },
                        enabled = draft.isNotBlank(),
                        modifier = Modifier.testTag("chat_send_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send message",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    msg: ChatPacket,
    timeLabel: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (msg.isOutgoing) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (msg.isOutgoing) 16.dp else 4.dp,
                bottomEnd = if (msg.isOutgoing) 4.dp else 16.dp,
            ),
            color = if (msg.isOutgoing) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surface
            },
            border = if (msg.isOutgoing) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!msg.isOutgoing) {
                    Text(
                        text = msg.senderName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = msg.body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (msg.isOutgoing) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (!msg.attachedFileName.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "📎 ${msg.attachedFileName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (msg.isOutgoing) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (msg.isOutgoing) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.78f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    if (msg.isOutgoing) {
                        Icon(
                            imageVector = if (msg.delivered) Icons.Rounded.DoneAll else Icons.Rounded.Check,
                            contentDescription = if (msg.delivered) "Delivered" else "Saved locally",
                            tint = if (msg.delivered) EmeraldTertiary else MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}
