package com.techpulse.app.ui.components

import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.ui.theme.LocalPriorityColors
import com.techpulse.app.ui.theme.Overline
import com.techpulse.app.ui.theme.Spacing
import com.techpulse.app.ui.theme.TechPulseTheme
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ---------------------------------------------------------------- formatting helpers (pure, unit-tested)

fun relativeTime(epochMillis: Long?, now: Long = System.currentTimeMillis()): String {
    if (epochMillis == null) return ""
    val minutes = (now - epochMillis) / 60_000
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "${minutes}m"
        minutes < 24 * 60 -> "${minutes / 60}h"
        minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)}d"
        else -> DateTimeFormatter.ofPattern("d MMM").format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))
    }
}

enum class DayBucket(val label: String) { TODAY("Today"), YESTERDAY("Yesterday"), EARLIER("Earlier") }

/** Groups a timestamp into the inbox sections, in the device time zone. */
fun dayBucket(epochMillis: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): DayBucket {
    val day = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        !day.isBefore(today) -> DayBucket.TODAY
        day == today.minusDays(1) -> DayBucket.YESTERDAY
        else -> DayBucket.EARLIER
    }
}

fun fullDate(epochMillis: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
    epochMillis?.let { DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").format(Instant.ofEpochMilli(it).atZone(zone)) } ?: ""

fun formatDeadline(iso: String?): String? = iso?.let { s ->
    runCatching { DateTimeFormatter.ofPattern("d MMM yyyy").format(LocalDate.parse(s)) }.getOrDefault(s)
}

/** Removes emoji and pictographic symbols so every surface stays text-and-icon only. */
fun String.withoutEmoji(): String = EMOJI.replace(this, "").replace(Regex("\\s{2,}"), " ").trim()

private val EMOJI = Regex(
    "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE0F}\\x{200D}\\x{20E3}\\x{1F1E6}-\\x{1F1FF}\\x{E0020}-\\x{E007F}]",
)

// ---------------------------------------------------------------- motion

/** True when the user turned animations off (Settings > Accessibility > Remove animations). */
@Composable
fun reducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** Subtle scale-down while pressed. */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource, pressedScale: Float = 0.985f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "press")
    return this.graphicsLayer { scaleX = scale; scaleY = scale }
}

// ---------------------------------------------------------------- semantic colours and icons

@Composable
fun priorityColor(priority: String): Color {
    val c = LocalPriorityColors.current
    return when (priority) {
        "critical" -> c.critical
        "high" -> c.high
        "low" -> c.low
        else -> c.normal
    }
}

fun categoryIcon(slug: String): ImageVector = when (slug) {
    "ai" -> Icons.Outlined.AutoAwesome
    "jobs" -> Icons.Outlined.WorkOutline
    "internships" -> Icons.Outlined.School
    "cloud" -> Icons.Outlined.Cloud
    "software_dev" -> Icons.Outlined.Code
    "security" -> Icons.Outlined.Shield
    "open_source" -> Icons.Outlined.Hub
    "research" -> Icons.Outlined.Science
    "certifications" -> Icons.Outlined.WorkspacePremium
    "hackathons" -> Icons.Outlined.EmojiEvents
    "skills" -> Icons.Outlined.Psychology
    "tech_companies" -> Icons.Outlined.Apartment
    else -> Icons.AutoMirrored.Outlined.Article
}

/** Short labels for filter chips (the full label is used elsewhere). */
fun categoryShortLabel(slug: String): String = when (slug) {
    "software_dev" -> "Development"
    "tech_companies" -> "Companies"
    "open_source" -> "Open source"
    else -> NotificationHelper.categoryLabel(slug)
}

// ---------------------------------------------------------------- brand

/** The TechPulse mark: a pulse line on a gradient tile. Drawn in code, so it is crisp at any size. */
@Composable
fun BrandMark(size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val gradient = TechPulseTheme.tokens.brandGradient
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(gradient),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size * 0.62f)) {
            val w = this.size.width; val h = this.size.height
            val p = Path().apply {
                moveTo(0f, h * 0.55f); lineTo(w * 0.24f, h * 0.55f); lineTo(w * 0.36f, h * 0.22f)
                lineTo(w * 0.54f, h * 0.86f); lineTo(w * 0.68f, h * 0.38f); lineTo(w * 0.76f, h * 0.55f); lineTo(w, h * 0.55f)
            }
            drawPath(p, Color.White, style = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("TechPulse", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp))
        Spacer(Modifier.width(6.dp))
        Text(
            "AI",
            style = Overline.copy(fontSize = 10.sp, letterSpacing = 0.8.sp),
            color = Color.White,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(TechPulseTheme.tokens.brandGradient)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

// ---------------------------------------------------------------- company identity

@Immutable
private data class BrandStyle(val mark: String, val color: Color)

/**
 * Company identity tile. Shows the company's initials on its brand colour, so every source is recognisable
 * at a glance without bundling third-party logo artwork into the APK.
 */
private val BRANDS: Map<String, BrandStyle> = mapOf(
    "openai" to BrandStyle("OA", Color(0xFF10A37F)),
    "anthropic" to BrandStyle("A", Color(0xFFD97757)),
    "google" to BrandStyle("G", Color(0xFF4285F4)),
    "google ai" to BrandStyle("G", Color(0xFF4285F4)),
    "google cloud" to BrandStyle("GC", Color(0xFF4285F4)),
    "google deepmind" to BrandStyle("DM", Color(0xFF3367D6)),
    "deepmind" to BrandStyle("DM", Color(0xFF3367D6)),
    "android" to BrandStyle("A", Color(0xFF3DDC84)),
    "microsoft" to BrandStyle("MS", Color(0xFF0078D4)),
    "azure" to BrandStyle("Az", Color(0xFF0089D6)),
    "aws" to BrandStyle("aws", Color(0xFFFF9900)),
    "amazon" to BrandStyle("a", Color(0xFFFF9900)),
    "amazon web services" to BrandStyle("aws", Color(0xFFFF9900)),
    "nvidia" to BrandStyle("NV", Color(0xFF76B900)),
    "meta" to BrandStyle("M", Color(0xFF0866FF)),
    "apple" to BrandStyle("A", Color(0xFF8E8E93)),
    "github" to BrandStyle("GH", Color(0xFF6E5494)),
    "hugging face" to BrandStyle("HF", Color(0xFFFFB000)),
    "cloudflare" to BrandStyle("CF", Color(0xFFF38020)),
    "mistral ai" to BrandStyle("Mi", Color(0xFFFA520F)),
    "mistral" to BrandStyle("Mi", Color(0xFFFA520F)),
    "deepseek" to BrandStyle("DS", Color(0xFF4D6BFE)),
    "xai" to BrandStyle("x", Color(0xFF6B7280)),
    "perplexity" to BrandStyle("P", Color(0xFF20B8CD)),
    "cohere" to BrandStyle("Co", Color(0xFF39594D)),
    "ollama" to BrandStyle("Ol", Color(0xFF6B7280)),
    "jetbrains" to BrandStyle("JB", Color(0xFFFC801D)),
    "kotlin" to BrandStyle("K", Color(0xFF7F52FF)),
    "databricks" to BrandStyle("DB", Color(0xFFFF3621)),
    "stripe" to BrandStyle("S", Color(0xFF635BFF)),
    "scale ai" to BrandStyle("SC", Color(0xFF6E56CF)),
    "mongodb" to BrandStyle("Mo", Color(0xFF00ED64)),
    "razorpay" to BrandStyle("Rp", Color(0xFF0C2451)),
    "groww" to BrandStyle("Gw", Color(0xFF00D09C)),
    "cred" to BrandStyle("CR", Color(0xFF1F1F1F)),
    "cisa" to BrandStyle("CI", Color(0xFF005288)),
    "arxiv" to BrandStyle("ar", Color(0xFFB31B1B)),
)

private fun brandFor(name: String?): BrandStyle? {
    val key = name?.trim()?.lowercase()?.replace(Regex("[^a-z0-9 ]"), "")?.replace(Regex("\\s+"), " ") ?: return null
    return BRANDS[key] ?: BRANDS.entries.firstOrNull { key.startsWith(it.key + " ") }?.value
}

private fun initials(name: String): String {
    val words = name.trim().split(Regex("[\\s\\-_:/]+")).filter { it.isNotBlank() && it.first().isLetterOrDigit() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(2).replaceFirstChar { it.uppercase() }
        else -> (words[0].first().toString() + words[1].first()).uppercase()
    }
}

@Composable
fun CompanyLogo(name: String?, fallback: String = "", size: Dp = 40.dp, category: String? = null, modifier: Modifier = Modifier) {
    val label = name?.takeIf { it.isNotBlank() } ?: fallback
    val brand = brandFor(name) ?: brandFor(fallback)
    val tokens = TechPulseTheme.tokens
    val shape = RoundedCornerShape(size * 0.28f)
    if (brand == null && label.isBlank() && category != null) {
        Box(modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(categoryIcon(category), null, Modifier.size(size * 0.5f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val color = brand?.color ?: tokens.accent
    val text = brand?.mark ?: initials(label)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background((if (tokens.isDark && color.luminance() < 0.12f) color.lighten(0.35f) else color).copy(alpha = if (tokens.isDark) 0.18f else 0.12f))
            .border(1.dp, (if (tokens.isDark && color.luminance() < 0.12f) color.lighten(0.45f) else color).copy(alpha = if (tokens.isDark) 0.36f else 0.25f), shape)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // Keep every brand colour legible: lift dark brands on dark backgrounds, deepen light ones on light.
        val lum = color.luminance()
        val luminanceSafe = if (tokens.isDark) color.lighten(if (lum < 0.12f) 0.6f else 0.25f) else color.darken(if (lum > 0.5f) 0.35f else 0.15f)
        Text(
            text,
            color = luminanceSafe,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * if (text.length >= 3) 0.28f else 0.36f).sp,
            letterSpacing = (-0.3).sp,
            maxLines = 1,
        )
    }
}

private fun Color.lighten(f: Float) = Color(red + (1 - red) * f, green + (1 - green) * f, blue + (1 - blue) * f, alpha)
private fun Color.darken(f: Float) = Color(red * (1 - f), green * (1 - f), blue * (1 - f), alpha)

// ---------------------------------------------------------------- small building blocks

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier, icon: ImageVector? = null, filled: Boolean = false) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) color else color.copy(alpha = 0.13f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(12.dp), tint = if (filled) Color.White else color)
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = if (filled) Color.White else color, maxLines = 1)
    }
}

/** Kept for compatibility with existing call sites. */
@Composable
fun Tag(text: String, color: Color) = Pill(text, color)

@Composable
fun CategoryLabel(slug: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(categoryIcon(slug), null, Modifier.size(13.dp), tint = color)
        Spacer(Modifier.width(4.dp))
        Text(NotificationHelper.categoryLabel(slug), style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

/** Bordered surface used for every grouped block (detail sections, preference groups, settings). */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(Spacing.lg),
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = TechPulseTheme.tokens
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(tokens.card)
            .border(1.dp, tokens.border, MaterialTheme.shapes.large)
            .padding(contentPadding),
    ) {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = Spacing.md)) {
                if (icon != null) {
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(iconTint.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(icon, null, Modifier.size(16.dp), tint = iconTint) }
                    Spacer(Modifier.width(10.dp))
                }
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                trailing?.invoke(this)
            }
        }
        content()
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = Overline,
        color = TechPulseTheme.tokens.textFaint,
        modifier = modifier.semantics { heading() },
    )
}

// ---------------------------------------------------------------- notification card

/**
 * Inbox row. Swipe right toggles read, swipe left toggles bookmark (both snap back; the list updates from Room).
 * Unread rows get an accent rail, bolder title and an elevated surface; critical/high get a small priority pill.
 */
@Composable
fun NotificationCard(
    item: NotificationEntity,
    onClick: () -> Unit,
    onToggleBookmark: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleRead: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val unread = item.readAt == null
    val bookmarked = item.bookmarkedAt != null
    val state = rememberSwipeToDismissBoxState()

    SwipeToDismissBox(
        state = state,
        modifier = modifier.padding(horizontal = Spacing.lg, vertical = 5.dp),
        enableDismissFromStartToEnd = onToggleRead != null,
        enableDismissFromEndToStart = true,
        onDismiss = { value ->
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> onToggleRead?.invoke()
                SwipeToDismissBoxValue.EndToStart -> onToggleBookmark()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            scope.launch { state.snapTo(SwipeToDismissBoxValue.Settled) }
        },
        backgroundContent = { SwipeBackground(state.dismissDirection, unread, bookmarked) },
    ) {
        NotificationCardContent(
            item = item,
            onClick = onClick,
            onToggleBookmark = {
                haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                onToggleBookmark()
            },
            onToggleRead = onToggleRead,
        )
    }
}

@Composable
private fun RowScope.SwipeBackground(direction: SwipeToDismissBoxValue, unread: Boolean, bookmarked: Boolean) {
    val tokens = TechPulseTheme.tokens
    val (color, icon, label, alignment) = when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Quad(tokens.accent, if (unread) Icons.Outlined.DoneAll else Icons.Outlined.MarkEmailUnread, if (unread) "Mark read" else "Mark unread", Alignment.CenterStart)
        SwipeToDismissBoxValue.EndToStart -> Quad(tokens.accentViolet, if (bookmarked) Icons.Outlined.BookmarkBorder else Icons.Filled.Bookmark, if (bookmarked) "Remove" else "Save", Alignment.CenterEnd)
        SwipeToDismissBoxValue.Settled -> Quad(Color.Transparent, null, "", Alignment.Center)
    }
    Box(
        Modifier.fillMaxSize().clip(MaterialTheme.shapes.large).background(color.copy(alpha = 0.16f)).padding(horizontal = 22.dp),
        contentAlignment = alignment,
    ) {
        if (icon != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = color)
        }
    }
}

private data class Quad(val color: Color, val icon: ImageVector?, val label: String, val alignment: Alignment)

@Composable
fun NotificationCardContent(
    item: NotificationEntity,
    onClick: () -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleRead: (() -> Unit)? = null,
) {
    val tokens = TechPulseTheme.tokens
    val unread = item.readAt == null
    val bookmarked = item.bookmarkedAt != null
    val pColor = priorityColor(item.priority)
    val urgent = item.priority == "critical" || item.priority == "high"
    val interaction = remember { MutableInteractionSource() }
    val background by animateColorAsState(if (unread) tokens.cardElevated else tokens.card, tween(250), label = "cardBg")
    val borderColor = when {
        item.priority == "critical" && unread -> pColor.copy(alpha = 0.45f)
        unread -> tokens.borderStrong
        else -> tokens.border
    }
    val company = item.company?.takeIf { it.isNotBlank() } ?: item.sourceName
    val title = item.title.withoutEmoji()
    val body = item.body.withoutEmoji()

    Box(
        Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.large)
            .background(background)
            .border(1.dp, borderColor, MaterialTheme.shapes.large)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = buildString {
                    if (unread) append("Unread. ")
                    if (urgent) append("${item.priority} priority. ")
                    append("$company. ${NotificationHelper.categoryLabel(item.category)}. $title. ${relativeTime(item.createdAt)} ago")
                }
                customActions = listOfNotNull(
                    CustomAccessibilityAction(if (bookmarked) "Remove bookmark" else "Bookmark") { onToggleBookmark(); true },
                    onToggleRead?.let { CustomAccessibilityAction(if (unread) "Mark as read" else "Mark as unread") { it(); true } },
                )
            },
    ) {
        // Unread rail
        if (unread) Box(
            Modifier
                .padding(vertical = 18.dp)
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
                .background(if (urgent) pColor else tokens.accent)
                .align(Alignment.TopStart),
        )
        Row(Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp)) {
            CompanyLogo(company, item.sourceName, size = 40.dp, category = item.category)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        company,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        "  ${relativeTime(item.createdAt)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textFaint,
                        maxLines = 1,
                    )
                    if (unread) {
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (urgent) pColor else tokens.accent))
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryLabel(item.category, color = tokens.textFaint)
                    if (urgent) Pill(if (item.priority == "critical") "Critical" else "Important", pColor)
                    if (item.kind == "job") Pill("Job", tokens.accentViolet)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (body.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            BookmarkButton(bookmarked, onToggleBookmark)
        }
    }
}

@Composable
fun BookmarkButton(bookmarked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val tint by animateColorAsState(
        if (bookmarked) TechPulseTheme.tokens.accentViolet else TechPulseTheme.tokens.textFaint, label = "bookmarkTint",
    )
    val scale by animateFloatAsState(if (bookmarked) 1f else 0.92f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "bookmarkScale")
    IconButton(onClick = onToggle, modifier = modifier) {
        Icon(
            if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = if (bookmarked) "Remove bookmark" else "Bookmark",
            tint = tint,
            modifier = Modifier.scale(scale),
        )
    }
}

@Composable
fun DayHeader(bucket: DayBucket, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = Spacing.gutter, end = Spacing.gutter, top = Spacing.lg, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionLabel(bucket.label)
        Spacer(Modifier.width(Spacing.md))
        Box(Modifier.weight(1f).height(1.dp).background(TechPulseTheme.tokens.border))
    }
}

// ---------------------------------------------------------------- loading, empty, offline, error

/** Shimmering placeholder rows shaped like the real cards. Static when animations are turned off. */
@Composable
fun SkeletonList(rows: Int = 6, modifier: Modifier = Modifier) {
    val reduced = reducedMotion()
    val tokens = TechPulseTheme.tokens
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlight = MaterialTheme.colorScheme.surfaceContainerHighest
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -1f, targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "x",
    )
    val brush = if (reduced) Brush.linearGradient(listOf(base, base)) else Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x * 900f, 0f), end = Offset(x * 900f + 600f, 300f),
    )
    Column(modifier.fillMaxSize().padding(top = Spacing.sm).semantics { contentDescription = "Loading" }) {
        repeat(rows) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = 5.dp)
                    .clip(MaterialTheme.shapes.large)
                    .background(tokens.card)
                    .border(1.dp, tokens.border, MaterialTheme.shapes.large)
                    .padding(14.dp),
            ) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(brush))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Bar(0.38f, 10.dp, brush); Spacer(Modifier.height(12.dp))
                    Bar(0.92f, 14.dp, brush); Spacer(Modifier.height(7.dp))
                    Bar(0.7f, 14.dp, brush); Spacer(Modifier.height(10.dp))
                    Bar(0.5f, 10.dp, brush)
                }
            }
        }
    }
}

@Composable
private fun Bar(fraction: Float, height: Dp, brush: Brush) {
    Box(Modifier.fillMaxWidth(fraction).height(height).clip(RoundedCornerShape(5.dp)).background(brush))
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    action: Pair<String, () -> Unit>? = null,
    modifier: Modifier = Modifier,
) {
    val tokens = TechPulseTheme.tokens
    Column(
        modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSizeCircle(tokens.accent.copy(alpha = 0.06f)))
            Box(
                Modifier.size(60.dp).clip(CircleShape).background(tokens.accent.copy(alpha = 0.10f)).border(1.dp, tokens.accent.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(28.dp), tint = tokens.accent) }
        }
        Spacer(Modifier.height(Spacing.xl))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(Spacing.sm))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        action?.let { (label, onClick) ->
            Spacer(Modifier.height(Spacing.xl))
            SecondaryButton(label, onClick)
        }
    }
}

private fun Modifier.matchParentSizeCircle(color: Color) = this.fillMaxSize().clip(CircleShape).background(color)

@Composable
fun OfflineBanner(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = TechPulseTheme.tokens
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
            .clip(MaterialTheme.shapes.medium)
            .background(tokens.warning.copy(alpha = 0.10f))
            .border(1.dp, tokens.warning.copy(alpha = 0.28f), MaterialTheme.shapes.medium)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.CloudOff, null, Modifier.size(18.dp), tint = tokens.warning)
        Spacer(Modifier.width(10.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(vertical = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onRetry) { Text("Retry") }
    }
}

// ---------------------------------------------------------------- buttons

/** Primary call to action: brand gradient, full width by default. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
) {
    val tokens = TechPulseTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .heightIn(min = 52.dp)
            .pressScale(interaction, 0.98f)
            .clip(MaterialTheme.shapes.medium)
            .background(if (enabled) tokens.brandGradient else Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.surfaceContainerHighest)))
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(color = Color.White), enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        val content = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
        AnimatedVisibility(loading, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = content, strokeWidth = 2.dp)
        }
        if (!loading) Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = content); Spacer(Modifier.width(8.dp)) }
            Text(text, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    content: Color = MaterialTheme.colorScheme.onSurface,
) {
    val tokens = TechPulseTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .pressScale(interaction, 0.98f)
            .clip(MaterialTheme.shapes.medium)
            .background(tokens.card)
            .border(BorderStroke(1.dp, tokens.borderStrong), MaterialTheme.shapes.medium)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val c = if (enabled) content else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = c); Spacer(Modifier.width(8.dp)) }
            Text(text, style = MaterialTheme.typography.labelLarge, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Soft accent wash behind the top of a screen. */
fun Modifier.heroWash(brush: Brush): Modifier = this.drawBehind { drawRect(brush, size = size.copy(height = size.height)) }

@Composable
fun BoxScope.TopFade() {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(160.dp).background(TechPulseTheme.tokens.heroWash))
}

fun openInCustomTab(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
    if (uri.scheme != "https" && uri.scheme != "http") return
    runCatching { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri) }
}
