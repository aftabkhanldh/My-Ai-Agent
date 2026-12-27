package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus

private val RingCyan = Color(0xFF42E6F5)
private val RingViolet = Color(0xFF8B5CF6)
private val RingGold = Color(0xFFFFBE4A)
private val RingColors = listOf(RingCyan, RingViolet, RingGold, RingCyan)

@Composable
fun DeveloperPage() {
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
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
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dev_ring_glow",
    )

    Scaffold(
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
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("hero") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.size(164.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val glowBrush = Brush.radialGradient(
                                colors = listOf(
                                    RingCyan.copy(alpha = glowAlpha),
                                    RingViolet.copy(alpha = glowAlpha * 0.45f),
                                    Color.Transparent,
                                )
                            )
                            drawCircle(brush = glowBrush, radius = size.minDimension * 0.5f)
                            rotate(degrees = angle) {
                                drawCircle(
                                    brush = Brush.sweepGradient(RingColors),
                                    radius = size.minDimension * 0.44f,
                                    style = Stroke(width = 5.dp.toPx()),
                                )
                            }
                        }
                        Image(
                            painter = painterResource(R.drawable.aftab_profile),
                            contentDescription = "Aftab Khan",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(132.dp)
                                .clip(CircleShape),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Aftab Khan",
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Creator of RUAK AGENT",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item("social") {
                val container = MaterialTheme.colorScheme.primaryContainer
                val content = MaterialTheme.colorScheme.onPrimaryContainer
                CardGroup(title = { Text("Connect") }) {
                    item(
                        onClick = { context.openUrl("https://instagram.com/aftab.khan.in") },
                        leadingContent = { CardGroupIcon(HugeIcons.Sparkles, containerColor = container, contentColor = content) },
                        headlineContent = { Text("Instagram") },
                        supportingContent = { Text("@aftab.khan.in") },
                    )
                    item(
                        onClick = { context.openUrl("https://github.com/aftabkhanldh") },
                        leadingContent = { CardGroupIcon(HugeIcons.Github, containerColor = container, contentColor = content) },
                        headlineContent = { Text("GitHub") },
                        supportingContent = { Text("@aftabkhanldh") },
                    )
                }
            }

            item("portfolios") {
                val container = MaterialTheme.colorScheme.tertiaryContainer
                val content = MaterialTheme.colorScheme.onTertiaryContainer
                CardGroup(title = { Text("Portfolio & Projects") }) {
                    item(
                        onClick = { context.openUrl("https://the-aftab-archive.vercel.app") },
                        leadingContent = { CardGroupIcon(HugeIcons.Earth, containerColor = container, contentColor = content) },
                        headlineContent = { Text("The Aftab Archive") },
                        supportingContent = {
                            Text("Mera portfolio: mere projects yahan dikhte hain, aur yahan se aap mujhe hire kar sakte ho")
                        },
                    )
                    item(
                        onClick = { context.openUrl("https://aftab-portfolio-eta.vercel.app") },
                        leadingContent = { CardGroupIcon(HugeIcons.Link01, containerColor = container, contentColor = content) },
                        headlineContent = { Text("Portfolio site") },
                        supportingContent = { Text("https://aftab-portfolio-eta.vercel.app") },
                    )
                }
            }

            item("attribution") {
                CardGroup(title = { Text("Project") }) {
                    item(
                        onClick = { context.openUrl("https://github.com/aftabkhanldh/My-Ai-Agent") },
                        leadingContent = {
                            Image(
                                painter = painterResource(R.drawable.ruak_logo),
                                contentDescription = "RUAK AGENT",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape),
                            )
                        },
                        headlineContent = { Text("RUAK AGENT") },
                        supportingContent = { Text("Open-source Android coding agent forked from RikkaHub (GNU AGPL-3.0)") },
                    )
                }
            }
        }
    }
}
