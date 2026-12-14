// SongInfoRow.kt

package com.mochyy.mochymusic.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.PlayerHorizontalPadding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.mochyy.mochymusic.constants.ShowFormatBadgeKey
import com.mochyy.mochymusic.constants.ShowFormatSampleRateKey
import com.mochyy.mochymusic.utils.rememberPreference
import com.mochyy.mochymusic.ui.component.RemoteFocus

@Composable
fun SongInfoRow(
    modifier: Modifier = Modifier,
    // read by the chevron alone, so opening its menu doesn't recompose this row or the player around it
    isExpandMenuOpen: () -> Boolean = { false },
    // hides this row's chevron while the lyrics page's (the same control, moved) is up; read while drawing
    hideChevron: () -> Boolean = { false },
    onToggleExpandMenu: () -> Unit = {},
    onTitlePositioned: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    onChevronPositioned: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    /** Sends a heart flying when the like button likes the song. */
    likeBurst: LikeBurstState? = null,
    /** What the round button beside the chevron does (set in the editor's menu); a like out of the box. */
    sideAction: com.mochyy.mochymusic.ui.player.studio.PlayerMenuAction = com.mochyy.mochymusic.ui.player.studio.PlayerMenuAction.LIKE,
    /** [sideAction] is on (repeat on, shuffle on, a sleep timer running...), for its highlight. */
    sideActive: Boolean = false,
    onSideAction: (com.mochyy.mochymusic.ui.player.studio.PlayerMenuAction) -> Unit = {},
    /** Where the two round buttons sit, for the editor, which pulls copies of them forward. */
    onSidePlaced: ((androidx.compose.ui.layout.LayoutCoordinates) -> Unit)? = null,
    onChevronPlaced: ((androidx.compose.ui.layout.LayoutCoordinates) -> Unit)? = null,
    /** On the two round buttons themselves: the editor lifts them off the row to edit them. */
    sideModifier: Modifier = Modifier,
    chevronModifier: Modifier = Modifier,
    /** A tap on the title and artist: the song's details sheet (its artists, album, about). */
    onSongInfoClick: (() -> Unit)? = null,
    /** A tap on the format badge: the playing stream's info, straight away. */
    onStreamInfoClick: (() -> Unit)? = null,
    // how much of the title and artist shows, the page header's title takes their place as a page opens drawn exactly like them so this hides them the moment it does, read while drawing
    infoAlpha: () -> Float = { 1f },
    // how far the format badge has tucked into the title's end, 0 to 1; it has nowhere to go in the header, so it slides away as a page opens
    badgeTuck: () -> Float = { 0f },
    /** Where the side button goes as a page opens (into the page's button column, or behind the chevron). */
    sideLayer: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)? = null,
    onSidePositioned: (androidx.compose.ui.geometry.Rect) -> Unit = {},
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val trackInfo by playerConnection.uiState.trackInfo.collectAsState()
    // the player's row of songs: the title rides it with the cover
    val carousel = LocalSongCarousel.current

    val (showFormatBadge) = rememberPreference(ShowFormatBadgeKey, defaultValue = true)
    val (showSampleRate) = rememberPreference(ShowFormatSampleRateKey, defaultValue = false)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PlayerHorizontalPadding)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .onGloballyPositioned { onTitlePositioned(it.boundsInRoot()) }
                .then(
                    if (onSongInfoClick != null) {
                        Modifier.clickable(
                            interactionSource = null,
                            indication = RemoteFocus,
                            onClick = onSongInfoClick,
                        )
                    } else Modifier
                )

                // only the last few dp fade here to soften what slides past the edge on a sogn change, each line fades its own overflow so the format badge stays crisp, and the left edge fades only while a title is crossing it or the outgoing title's first letters were sliced off
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edge = (TitleEdgeFade.toPx() / size.width).coerceIn(0f, 1f)
                    val fade = Brush.horizontalGradient(
                        0f to Color.Black,
                        (1f - edge) to Color.Black,
                        1f to Color.Transparent,
                    )
                    val leftFadeWidth = TitleEdgeFade.toPx() * 2f
                    val leftFade = Brush.horizontalGradient(
                        0f to Color.Black,
                        1f to Color.Transparent,
                        endX = leftFadeWidth,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(brush = fade, blendMode = BlendMode.DstIn)
                        val crossing = carousel?.let { row ->
                            // strongest half way between two songs, none at either end
                            val between = row.position - kotlin.math.floor(row.position)
                            (minOf(between, 1f - between) * 8f).coerceIn(0f, 1f)
                        } ?: 0f
                        if (crossing > 0f) {
                            drawRect(
                                brush = leftFade,
                                size = androidx.compose.ui.geometry.Size(leftFadeWidth, size.height),
                                alpha = crossing,
                                blendMode = BlendMode.DstOut,
                            )
                        }
                    }
                }
        ) {
            // the leaving and arriving songs' lines, riding the row with the cover
            Box(modifier = Modifier.fillMaxWidth()) {
                if (carousel == null) {
                    SongLines(
                        mediaId = trackInfo.mediaId,
                        title = trackInfo.title,
                        artist = trackInfo.artist,
                        showFormatBadge = showFormatBadge,
                        showSampleRate = showSampleRate,
                        infoAlpha = infoAlpha,
                        badgeTuck = badgeTuck,
                        onBadgeClick = onStreamInfoClick,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    for (slot in rememberTextSlots(carousel)) {
                        key(slot.uid) {
                            SongLines(
                                mediaId = slot.mediaId,
                                title = slot.title,
                                artist = slot.artist,
                                showFormatBadge = showFormatBadge,
                                showSampleRate = showSampleRate,
                                infoAlpha = infoAlpha,
                                badgeTuck = badgeTuck,
                                onBadgeClick = onStreamInfoClick,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .carouselText(carousel, slot),
                            )
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            val sidePlaced = (onSidePlaced?.let { Modifier.onGloballyPositioned(it) } ?: Modifier)
                .onGloballyPositioned { onSidePositioned(it.boundsInRoot()) }
                .then(sideModifier)
                .then(if (sideLayer != null) Modifier.graphicsLayer(sideLayer) else Modifier)
            if (sideAction == com.mochyy.mochymusic.ui.player.studio.PlayerMenuAction.LIKE) {
                PressScaleActionButton(
                    icon = if (trackInfo.liked) R.drawable.ic_untitled_heart else R.drawable.ic_untitled_heart_unfill,
                    tint = if (trackInfo.liked) Color.White else Color.White.copy(alpha = 0.85f),
                    containerColor = if (trackInfo.liked) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.15f),
                    onClick = {
                        if (likeBurst != null) {
                            likeBurst.likeFromButton(LikeSlot.PLAYER, trackInfo.liked, playerConnection::toggleLike)
                        } else {
                            playerConnection.toggleLike()
                        }
                    },
                    hasShadow = false,
                    modifier = sidePlaced.likeButtonTarget(likeBurst, LikeSlot.PLAYER),
                )
            } else {
                PressScaleActionButton(
                    icon = sideAction.icon,
                    tint = if (sideActive) Color.White else Color.White.copy(alpha = 0.85f),
                    containerColor = if (sideActive) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.15f),
                    onClick = { onSideAction(sideAction) },
                    hasShadow = false,
                    modifier = sidePlaced,
                )
            }
            RowChevron(
                open = isExpandMenuOpen,
                hidden = hideChevron,
                onClick = onToggleExpandMenu,
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        onChevronPositioned(coords.boundsInRoot())
                        onChevronPlaced?.invoke(coords)
                    }
                    .then(chevronModifier),
            )
        }
    }
}

// the row as it sits in the player, drawn from the same parts with a made-up song, for setup's tutorial where nothing is playing
@Composable
internal fun SongInfoStill(
    title: String,
    artist: String,
    modifier: Modifier = Modifier,
    chevronHidden: Boolean = false,
    onChevronClick: (() -> Unit)? = null,
    onChevronPlaced: ((LayoutCoordinates) -> Unit)? = null,
    chevronOverlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PlayerHorizontalPadding),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            FadingOverflowText(
                text = title,
                style = androidx.compose.material3.MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
            )
            Text(
                text = artist,
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            PressScaleActionButton(
                icon = R.drawable.ic_untitled_heart_unfill,
                tint = Color.White.copy(alpha = 0.85f),
                containerColor = Color.White.copy(alpha = 0.15f),
                onClick = {},
            )
            Box(contentAlignment = Alignment.Center) {
                PressScaleActionButton(
                    icon = R.drawable.expand_less,
                    tint = Color.White.copy(alpha = 0.90f),
                    containerColor = Color.White.copy(alpha = 0.15f),
                    onClick = { onChevronClick?.invoke() },
                    modifier = Modifier
                        .onGloballyPositioned { onChevronPlaced?.invoke(it) }
                        .graphicsLayer { alpha = if (chevronHidden) 0f else 1f },
                )
                chevronOverlay?.invoke(this)
            }
        }
    }
}

// the chevron on its own, so its menu opening and its colour fade recompose this button and nothing around it
@Composable
private fun RowChevron(open: () -> Boolean, hidden: () -> Boolean, onClick: () -> Unit, modifier: Modifier) {
    val isOpen = open()
    val arrowRotation by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        label = "arrowRot",
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 380f)
    )
    val arrowScale by animateFloatAsState(
        targetValue = if (isOpen) 0.86f else 1f,
        label = "arrowScale",
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 380f)
    )
    val chevronBgColor by animateColorAsState(
        targetValue = if (isOpen) Color.White.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.15f),
        label = "chevronBgColor",
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
    )
    val chevronTint by animateColorAsState(
        targetValue = if (isOpen) Color.White else Color.White.copy(alpha = 0.90f),
        label = "chevronTint",
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
    )
    PressScaleActionButton(
        icon = R.drawable.expand_less,
        tint = chevronTint,
        containerColor = chevronBgColor,
        onClick = onClick,
        hasShadow = false,
        modifier = modifier.graphicsLayer {
            rotationZ = arrowRotation
            scaleX = arrowScale
            scaleY = arrowScale
            alpha = if (isOpen || hidden()) 0f else 1f
        }
    )
}

/** One song's title, format badge and artist. */
@Composable
private fun SongLines(
    mediaId: String,
    title: String,
    artist: String,
    showFormatBadge: Boolean,
    showSampleRate: Boolean,
    infoAlpha: () -> Float,
    badgeTuck: () -> Float,
    onBadgeClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    Column(modifier = modifier) {
        // each song keeps its own badge through the slide
        val facts by remember(mediaId) {
            playerConnection.streamFacts(mediaId)
        }.collectAsState(initial = null)
        val larp = rememberLarpMode()
        val badge = when {
            larp != null -> larpBadgeText(larp)
            showFormatBadge -> streamBadgeText(facts, showSampleRate)
            else -> null
        }
        // what the badge said, so it can still say it while it leaves
        val lastBadge = remember { arrayOfNulls<String>(1) }
        if (badge != null) lastBadge[0] = badge

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            // a long title gives way to the badge, it ends short of it, fades out where it's cut and scrolls by as it did against the buttons
            FadingOverflowText(
                text = title,
                style = androidx.compose.material3.MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .graphicsLayer { alpha = infoAlpha() },
            )
            // toward the title's end, which is the right side on an rtl title
            val tuckSide = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f
            AnimatedVisibility(
                visible = badge != null,
                // cut at the title's end, so the badge slides into it and disappears instead of drifting over the words
                modifier = Modifier.clipToBounds(),
                enter = fadeIn(tween(220)) + expandHorizontally(tween(280, easing = FastOutSlowInEasing), expandFrom = Alignment.Start),
                exit = fadeOut(tween(160)) + shrinkHorizontally(tween(240, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Start),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.graphicsLayer {
                        val tuck = badgeTuck()
                        translationX = tuckSide * size.width * tuck
                        // a little fade near the end, so its last sliver doesn't blink out at the edge
                        alpha = 1f - tuck * tuck
                    },
                ) {
                    Spacer(Modifier.width(8.dp))
                    StreamFormatBadge(
                        text = badge ?: lastBadge[0].orEmpty(),
                        modifier = if (onBadgeClick != null) {
                            Modifier.clickable(interactionSource = null, indication = RemoteFocus, onClick = onBadgeClick)
                        } else Modifier,
                    )
                    // clear of the row's edge fade
                    Spacer(Modifier.width(TitleEdgeFade))
                }
            }
        }
        if (artist.isNotBlank()) {
            Text(
                text = artist,
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = infoAlpha() }
                    .trailingFade()
                    .basicMarquee(iterations = 1, initialDelayMillis = 3000, velocity = 30.dp)
            )
        }
    }
}

/** How much of the song info's right edge fades, softening what slides past it. */
private val TitleEdgeFade = 10.dp

/** The song info's old fade: its last 18%, transparent at the edge; [cut] says when it applies. */
private fun Modifier.trailingFade(cut: (shownWidth: Float) -> Boolean = { true }): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val fade = Brush.horizontalGradient(
            0f to Color.Black,
            0.82f to Color.Black,
            1f to Color.Transparent,
        )
        onDrawWithContent {
            drawContent()
            if (cut(size.width)) drawRect(brush = fade, blendMode = BlendMode.DstIn)
        }
    }

/** How slowly a long title glides by, per second. */
private val TitleScrollSpeed = 24.dp

/** How long a long title rests at its start before it glides off again. */
private const val TitleScrollRestMs = 2600L

/** The space between the title's end and its next pass coming in behind it. */
private val TitleLoopGap = 56.dp

/** How far in from each edge the gliding title melts away. */
private val TitleScrollFade = 22.dp

// a gentle start and landing, so the glide never jolts off its rest or into it
private val TitleGlideEasing = androidx.compose.animation.core.CubicBezierEasing(0.33f, 0f, 0.67f, 1f)

// one line that, when it doesn't fit, rests then glides slowly off to the start and comes back in behind itself like on spotify, melting away softly at the edge it leaves by and the edge it comes in from; a title that fits sits still and unfaded so whatever follows like the format badge meets its last letter
@Composable
internal fun FadingOverflowText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    var fullWidth by remember { mutableIntStateOf(0) }
    var shownWidth by remember { mutableIntStateOf(0) }
    val overflowing = shownWidth > 0 && fullWidth > shownWidth + 0.5f
    val gapPx = with(density) { TitleLoopGap.toPx() }
    val loopPx = fullWidth + gapPx
    val glide = remember(text) { androidx.compose.animation.core.Animatable(0f) }
    // only glides on the open player, the mini player under it doesn't need a title moving behind the sheet
    val sheet = com.mochyy.mochymusic.ui.component.LocalPlayerBottomSheetState.current
    val playerOpen by remember(sheet) { androidx.compose.runtime.derivedStateOf { sheet?.isExpanded != false } }

    androidx.compose.runtime.LaunchedEffect(text, overflowing, loopPx, playerOpen) {
        glide.snapTo(0f)
        if (!overflowing || !playerOpen) return@LaunchedEffect
        val speedPx = with(density) { TitleScrollSpeed.toPx() }
        val millis = (loopPx / speedPx * 1000f).toInt().coerceAtLeast(1)
        while (true) {
            kotlinx.coroutines.delay(TitleScrollRestMs)
            glide.animateTo(loopPx, tween(durationMillis = millis, easing = TitleGlideEasing))
            // the pass behind has landed exactly where this one started, so jumping back shows no change
            glide.snapTo(0f)
        }
    }

    androidx.compose.ui.layout.Layout(
        content = {
            Text(
                text = text,
                style = style,
                maxLines = 1,
                softWrap = false,
                color = color,
                onTextLayout = { fullWidth = it.size.width },
            )
            // the next pass, only drawn while the title is cut and gliding
            if (overflowing) {
                Text(text = text, style = style, maxLines = 1, softWrap = false, color = color)
            }
        },
        modifier = modifier
            .clipToBounds()
            .graphicsLayer { compositingStrategy = if (overflowing) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithContent {
                drawContent()
                if (!overflowing) return@drawWithContent
                val fade = TitleScrollFade.toPx().coerceAtMost(size.width / 3f)
                val edge = fade / size.width
                // the edge it leaves by melts only while text is crossing it, so the title's first letters are crisp at rest
                val travelled = glide.value
                val leaving = (minOf(travelled, loopPx - travelled) / fade).coerceIn(0f, 1f)
                val startAlpha = 1f - leaving
                val rtl = layoutDirection == LayoutDirection.Rtl
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = if (rtl) 0f else startAlpha),
                        edge to Color.Black,
                        1f - edge to Color.Black,
                        1f to Color.Black.copy(alpha = if (rtl) startAlpha else 0f),
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity)) }
        val first = placeables.first()
        val width = first.width.coerceAtMost(constraints.maxWidth).coerceAtLeast(constraints.minWidth)
        // toward the start: left on a left-to-right screen, right on a right-to-left one
        val toStart = if (layoutDirection == LayoutDirection.Rtl) 1f else -1f
        layout(width, first.height) {
            if (width != shownWidth) shownWidth = width
            // read while placing, so the glide moves the text without recomposing
            first.placeRelativeWithLayer(0, 0) { translationX = toStart * glide.value }
            placeables.getOrNull(1)?.placeRelativeWithLayer(0, 0) { translationX = toStart * (glide.value - loopPx) }
        }
    }
}

/** Shared with the lyrics page, so its repeat/like pair matches the player's exactly. */
@Composable
fun PressScaleActionButton(
    icon: Int,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    boldIcon: Boolean = false,
    badgeText: String? = null,
    hasShadow: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 34.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 720f),
        label = "pressScaleActionButton"
    )

    // the tap is taken on a box that holds still and the press only shrinks what's drawn inside it, with the click on the shrinking layer its bounds shrank under a resting finger and on some screens a tap near the edge was dropped, the chevron that wouldn't open on some phones
    Box(
        modifier = modifier
            .size(size)
            .clickable(
                indication = RemoteFocus,
                interactionSource = interactionSource,
                onClick = onClick
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = scale; scaleY = scale }
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (hasShadow) Modifier.shadow(elevation = 6.dp, shape = CircleShape, clip = false)
                        else Modifier
                    )
                    .clip(CircleShape)
                    .background(containerColor)
            ) {

                if (boldIcon) {
                    androidx.compose.foundation.Image(
                        painter = painterResource(icon),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(tint),
                        modifier = Modifier
                            .size(18.dp)
                            .offset(x = 0.45.dp)
                    )
                }
                androidx.compose.foundation.Image(
                    painter = painterResource(icon),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(tint),
                    modifier = Modifier.size(18.dp)
                )
            }
            // outside the round clip, sitting on the rim: inside it the circle cut the 1 in half
            if (badgeText != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .size(12.dp)
                        .clip(RoundedCornerShape(50))
                        .background(tint)
                ) {
                    Text(
                        text = badgeText,
                        color = Color.Black,
                        fontSize = 7.sp,
                        lineHeight = 7.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }
}
