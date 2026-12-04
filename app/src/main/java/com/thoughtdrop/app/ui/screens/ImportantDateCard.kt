package com.thoughtdrop.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thoughtdrop.app.data.model.NoteEntity
import com.thoughtdrop.app.ui.theme.GlassBorderBrush
import com.thoughtdrop.app.ui.theme.TextMuted
import com.thoughtdrop.app.ui.theme.TextPrimary
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun ImportantDateCard(
    note: NoteEntity,
    onCardClick: () -> Unit,
    onSyncCalendarClick: () -> Unit,
    onDelete: () -> Unit,
    accentColor: Color = Color(0xFFF59E0B)
) {
    val eventDateStr = note.eventDate ?: return
    val (monthLabel, dayLabel, countdownLabel) = remember(eventDateStr) {
        val parts = eventDateStr.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
        val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
        val d = parts.getOrNull(2)?.toIntOrNull() ?: 1

        val eventCal = Calendar.getInstance().apply {
            set(y, m, d, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val diffDays = ((eventCal.timeInMillis - todayCal.timeInMillis) / (1000 * 60 * 60 * 24)).toInt()
        val countdown = when {
            diffDays == 0 -> "Today"
            diffDays == 1 -> "Tomorrow"
            diffDays > 1 -> "In $diffDays days"
            else -> "${-diffDays}d ago"
        }

        val monthName = SimpleDateFormat("MMM", Locale.US).format(eventCal.time).uppercase()
        val dayNum = String.format(Locale.US, "%02d", d)
        Triple(monthName, dayNum, countdown)
    }

    val timeLabel = when (note.eventType) {
        "full_day" -> "All Day"
        "timed" -> note.eventTime ?: "09:00"
        else -> "8:00 AM (Morning)"
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xCC0D1913),
        border = BorderStroke(1.2.dp, GlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCardClick() }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Left: Dedicated Calendar Date Block
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                    modifier = Modifier.width(64.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                    ) {
                        Text(
                            text = monthLabel,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = dayLabel,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimary,
                            lineHeight = 28.sp
                        )
                    }
                }

                // Right: Event Details
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Countdown Badge
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0x2610B981)
                            ) {
                                Text(
                                    text = countdownLabel,
                                    color = Color(0xFF34D399),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                )
                            }
                            // Time / All-Day Badge
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0x1FFFFFFF)
                            ) {
                                Text(
                                    text = timeLabel,
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                )
                            }
                            if (!note.recurrenceRule.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0x2610B981)
                                ) {
                                    Text(
                                        text = "🔁 ${note.recurrenceLabel ?: "Recurring"}",
                                        color = Color(0xFF6EE7B7),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                    )
                                }
                            }
                        }

                        // Delete button
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(0x14FFFFFF))
                                .clickable { onDelete() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete Date",
                                tint = TextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = note.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (note.summary.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = note.summary,
                            fontSize = 12.sp,
                            color = Color(0xFFD1D5DB),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 16.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = Color(0x1AFFFFFF), thickness = 0.8.dp)
            Spacer(modifier = Modifier.height(10.dp))

            // Google Calendar Sync Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (note.calendarSynced) "✓ Synced to Google Calendar" else "Not yet in Google Calendar",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (note.calendarSynced) Color(0xFF34D399) else TextMuted
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (note.calendarSynced) Color(0x2610B981) else accentColor,
                    modifier = Modifier.clickable { onSyncCalendarClick() }
                ) {
                    Text(
                        text = if (note.calendarSynced) "Open Calendar" else "📅 Sync Now",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (note.calendarSynced) Color(0xFF6EE7B7) else Color.Black,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}
