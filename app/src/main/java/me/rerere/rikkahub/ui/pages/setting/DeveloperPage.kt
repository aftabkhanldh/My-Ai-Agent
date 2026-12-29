package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Rocket01
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LocalLiveAnimeConfig
import me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled
import me.rerere.rikkahub.ui.theme.RuakAnimatedBanner
import me.rerere.rikkahub.ui.theme.RuakScaffold
import me.rerere.rikkahub.ui.theme.liveAnimeBorder
import me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor
import me.rerere.rikkahub.ui.theme.ruakPressGlow
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus

private val RingBlue = Color(0xFF4C8DFF)
private val RingCyan = Color(0xFF00E5FF)
private val RingViolet = Color(0xFFB14EFF)
private val RingColors = listOf(RingCyan, RingBlue, RingViolet, RingCyan)

/**
 * Premium Developer portfolio page for Aftab Khan:
 * animated hero banner, large framed photo with rotating gradient halo, gradient name,
 * primary Hire Me button, and glass link cards showing FULL addresses (no `@` handles,
 * no invented bios or metrics). Adds extra bottom navigation bar clearance.
 */
@Composable
fun DeveloperPage() {
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val liveAnimeOn = LocalLiveAnimeEnabled.current
    val liveAnimeConfig = LocalLiveAnimeConfig.current

    val transition = rememberInfiniteTransition(label = "dev_avatar_ring")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "dev_ring_rotation",
    )
    val glowAlpha by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.68f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dev_ring_glow",
    )

    RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Developer") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = innerPadding + PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item("hero_portfolio") {
                val heroShape = RoundedCornerShape(28.dp)
                val heroBg = if (liveAnimeOn) ruakGlassSurfaceColor(0.62f) else MaterialTheme.colorScheme.surfaceContainer
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(heroShape)
                        .background(heroBg)
                        .liveAnimeBorder(
                            enabled = true,
                            animated = liveAnimeConfig.animatedBorder,
                            shape = heroShape,
                        )
                        .padding(bottom = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Animated procedural hero banner
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp),
                    ) {
                        RuakAnimatedBanner(modifier = Modifier.fillMaxSize())
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.48f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "RUAK AGENT",
                                color = RingCyan,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // Large framed photo overlapping banner with rotating gradient ring + soft glow
                    Box(
                        modifier = Modifier
                            .offset(y = (-64).dp)
                            .size(164.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val glowBrush = Brush.radialGradient(
                                colors = listOf(
                                    RingCyan.copy(alpha = glowAlpha),
                                    RingViolet.copy(alpha = glowAlpha * 0.48f),
                                    Color.Transparent,
                                )
                            )
                            drawCircle(brush = glowBrush, radius = size.minDimension * 0.5f)
                            rotate(degrees = angle) {
                                drawCircle(
                                    brush = Brush.sweepGradient(RingColors),
                                    radius = size.minDimension * 0.44f,
                                    style = Stroke(width = 5.5.dp.toPx()),
                                )
                            }
                        }
                        Image(
                            painter = painterResource(R.drawable.aftab_profile),
                            contentDescription = "Aftab Khan",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(134.dp)
                                .clip(CircleShape),
                        )
                    }

                    // Pull text smoothly up under overlapping avatar
                    Column(
                        modifier = Modifier
                            .offset(y = (-48).dp)
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Aftab Khan",
                            style = TextStyle(
                                brush = Brush.horizontalGradient(listOf(RingCyan, RingBlue, RingViolet)),
                                fontSize = 32.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.6.sp,
                            ),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Creator of RUAK AGENT",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(18.dp))

                        val hireInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = { context.openUrl("https://the-aftab-archive.vercel.app") },
                            interactionSource = hireInteraction,
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RingBlue,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .fillMaxWidth(0.82f)
                                .height(48.dp)
                                .ruakPressGlow(
                                    interactionSource = hireInteraction,
                                    enabled = true,
                                    cornerRadiusDp = 18f,
                                ),
                        ) {
                            Icon(HugeIcons.Rocket01, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Hire Me",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                        }
                    }
                }
            }

            item("link_github") {
                DeveloperGlassLinkCard(
                    icon = HugeIcons.Github,
                    title = "GitHub",
                    subtitle = "github.com/aftabkhanldh",
                    accentColor = RingCyan,
                    onClick = { context.openUrl("https://github.com/aftabkhanldh") },
                )
            }
            item("link_instagram") {
                DeveloperGlassLinkCard(
                    icon = HugeIcons.Sparkles,
                    title = "Instagram",
                    subtitle = "instagram.com/aftab.khan.in",
                    accentColor = RingViolet,
                    onClick = { context.openUrl("https://instagram.com/aftab.khan.in") },
                )
            }
            item("link_archive") {
                DeveloperGlassLinkCard(
                    icon = HugeIcons.Earth,
                    title = "the-aftab-archive.vercel.app",
                    subtitle = "Mera portfolio: mere projects yahan dikhte hain, aur yahan se aap mujhe hire kar sakte ho",
                    accentColor = RingBlue,
                    onClick = { context.openUrl("https://the-aftab-archive.vercel.app") },
                )
            }
            item("link_portfolio") {
                DeveloperGlassLinkCard(
                    icon = HugeIcons.Link01,
                    title = "aftab-portfolio-eta.vercel.app",
                    subtitle = "Portfolio site",
                    accentColor = RingCyan,
                    onClick = { context.openUrl("https://aftab-portfolio-eta.vercel.app") },
                )
            }

            item("attribution") {
                val shape = RoundedCornerShape(22.dp)
                val bg = if (liveAnimeOn) ruakGlassSurfaceColor(0.56f) else MaterialTheme.colorScheme.surfaceContainer
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    shape = shape,
                    color = bg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .ruakPressGlow(interactionSource = interaction, enabled = true, cornerRadiusDp = 22f)
                        .liveAnimeBorder(enabled = true, animated = liveAnimeConfig.animatedBorder, shape = shape)
                        .clip(shape)
                        .clickable(interactionSource = interaction, indication = null) {
                            context.openUrl("https://github.com/aftabkhanldh/My-Ai-Agent")
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ruak_splash_mark),
                            contentDescription = "RUAK AGENT",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "RUAK AGENT",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Open-source Android coding agent forked from RikkaHub (GNU AGPL-3.0)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeveloperGlassLinkCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val liveAnimeOn = LocalLiveAnimeEnabled.current
    val liveAnimeConfig = LocalLiveAnimeConfig.current
    val shape = RoundedCornerShape(22.dp)
    val bg = if (liveAnimeOn) ruakGlassSurfaceColor(0.58f) else MaterialTheme.colorScheme.surfaceContainer
    val interaction = remember { MutableInteractionSource() }

    Surface(
        shape = shape,
        color = bg,
        modifier = Modifier
            .fillMaxWidth()
            .ruakPressGlow(interactionSource = interaction, enabled = true, cornerRadiusDp = 22f)
            .liveAnimeBorder(enabled = true, animated = liveAnimeConfig.animatedBorder, shape = shape)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
