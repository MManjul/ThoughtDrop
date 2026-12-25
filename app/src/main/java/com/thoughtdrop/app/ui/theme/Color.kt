package com.thoughtdrop.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// =========================================================================
// Leafora Balanced Obsidian & Luminous Mint Palette
// Rich deep obsidian canvas, frosted charcoal-sage acrylic surfaces,
// balanced multi-color category highlights, and radiant mint hero accents.
// =========================================================================

// Telemetry Matrix Obsidian & Hardware Carbon Palette
val StudioBg = Color(0xFF0B0C0E)                 // Matte hardware carbon
val StudioBgTopGlow = Color(0xFF121418)          // Elevated panel carbon
val StudioBgMidGlow = Color(0xFF0E1014)          // Mid carbon

// Frosted Hardware Panels
val GlassSurface = Color(0xEB121418)             // Telemetry card carbon
val GlassSurfaceElevated = Color(0xF2171A20)     // Elevated telemetry panel
val GlassSurfaceHighlight = Color(0xFF1E222A)    // Active / pressed panel
val GlassSurfacePill = Color(0xCC121418)         // Capsule pill
val GlassSurfaceSubtle = Color(0x990E1014)       // Subtle panel

// Hairline Matrix Borders
val GlassBorderTop = Color(0xFF38BDF8)           // Cyan highlight rim
val GlassBorderMid = Color(0xFF262930)           // Standard matrix border
val GlassBorderBottom = Color(0xFF1C1E24)        // Bottom rim

val GlassBorderBrush = Brush.verticalGradient(
    colors = listOf(
        Color(0x4438BDF8), // Subtle cyan-tinted specular top
        Color(0xFF262930), // Crisp matrix border
        Color(0xFF1C1E24)
    )
)

val SpecularGlassBorderBrush = GlassBorderBrush

val LivingGlassSurface = Color(0x18FFFFFF)        // 10% translucent white living glass
val LivingGlassEmeraldGlow = Color(0x4D10B981)    // 30% vibrant emerald bloom


val GlassBorderMint = Brush.verticalGradient(
    colors = listOf(
        Color(0xFFC5E1A5),
        Color(0x804ADE80),
        Color(0x2222C55E)
    )
)

// Standard surface aliases
val StudioSurface = GlassSurface
val StudioSurfaceElevated = GlassSurfaceElevated
val StudioSurfaceHighlight = GlassSurfaceHighlight
val StudioBorder = Color(0xFF262930)
val StudioBorderSubtle = Color(0xFF1C1E24)
val StudioBorderFocus = Color(0xFF38BDF8)

// Radiant Luminous Mint & Emerald Accents (Reference Leafora buttons & badges)
val AccentMint = Color(0xFF86EFAC)               // Soft luminous mint
val AccentMintBright = Color(0xFFC5E1A5)         // Radiant pale lime-mint
val AccentMintGlow = Color(0x6686EFAC)           // Mint ambient drop-shadow glow
val AccentEmerald = Color(0xFF22C55E)            // Vivid emerald
val AccentAmber = Color(0xFFF59E0B)              // Warm amber indicator
val AccentGold = Color(0xFFFBBF24)               // Warm gold star
val AccentOrange = Color(0xFFFB923C)             // Sunset orange
val AccentCoral = Color(0xFFF87171)              // Recording crimson
val AccentCoralGlow = Color(0x4DF87171)          // Soft recording ambient glow
val AccentViolet = Color(0xFF86EFAC)             // Brand accent mapped to Mint
val AccentSky = Color(0xFF38BDF8)                // Sky cyan for reminders

// Signature Radiant Luminous Mint Button Gradient (Leafora hero button)
val AmberGradient = Brush.horizontalGradient(
    colors = listOf(
        Color(0xFFC5E1A5),
        Color(0xFFA3E635),
        Color(0xFF86EFAC)
    )
)

val AmberGradientVertical = Brush.verticalGradient(
    colors = listOf(
        Color(0xFFC5E1A5),
        Color(0xFF86EFAC)
    )
)

val MintGradient = AmberGradient
val MintGradientVertical = AmberGradientVertical
val GlassBorderAmber = GlassBorderMint

// High-Contrast Leafora Typography
val TextPrimary = Color(0xFFF4FAF6)              // Crisp pure mint-white
val TextSecondary = Color(0xFFA3C9B0)            // Soft luminous sage
val TextMuted = Color(0xFF6B8F77)                // Deep forest sage
val TextDisabled = Color(0xFF3E5747)             // Disabled micro-caption

// Button Content (Dark text on radiant mint pill)
val TextOnMint = Color(0xFF06180D)

// Backwards-compatible legacy aliases for QuickRecordActivity and other views
val ObsidianBg = StudioBg
val ObsidianSurface = StudioSurface
val ObsidianSurfaceElevated = StudioSurfaceElevated
val ObsidianSurfaceHighlight = StudioSurfaceHighlight
val ObsidianBorder = StudioBorder
val ObsidianBorderSubtle = StudioBorderSubtle
val AccentAmberGlow = AccentMintGlow
val AccentGoldLight = AccentMintBright
val AccentAmberLight = AccentMintBright
val NebulaViolet = AccentMint
val NebulaVioletLight = AccentMintBright
val NebulaCyan = AccentSky
val NebulaCyanLight = AccentSky
val NebulaPink = Color(0xFFF472B6)
val NebulaPinkLight = Color(0xFFF472B6)
val NebulaAmber = AccentMint
val NebulaAmberLight = AccentMintBright
val NebulaRecordRose = AccentCoral
val NebulaEmerald = AccentEmerald
val NebulaEmeraldLight = AccentMintBright

data class CategoryStyle(
    val primary: Color,
    val bg: Color,
    val iconSymbol: String = ""
)

fun getCategoryStyle(category: String): CategoryStyle {
    val lower = category.lowercase().trim()
    return when {
        lower.contains("work") || lower.contains("meet") || lower.contains("client") -> CategoryStyle(
            primary = Color(0xFFA78BFA), // Elegant violet
            bg = Color(0x26A78BFA),
            iconSymbol = "work"
        )
        lower.contains("idea") || lower.contains("brainstorm") -> CategoryStyle(
            primary = Color(0xFFFBBF24), // Warm radiant gold
            bg = Color(0x26FBBF24),
            iconSymbol = "idea"
        )
        lower.contains("task") || lower.contains("todo") || lower.contains("check") -> CategoryStyle(
            primary = Color(0xFF34D399), // Fresh emerald mint
            bg = Color(0x2634D399),
            iconSymbol = "task"
        )
        lower.contains("personal") || lower.contains("life") || lower.contains("home") -> CategoryStyle(
            primary = Color(0xFFF472B6), // Soft rose
            bg = Color(0x26F472B6),
            iconSymbol = "personal"
        )
        lower.contains("urgent") || lower.contains("important") || lower.contains("alert") -> CategoryStyle(
            primary = Color(0xFFF87171), // Coral alert
            bg = Color(0x26F87171),
            iconSymbol = "urgent"
        )
        else -> CategoryStyle(
            primary = AccentMintBright,
            bg = Color(0x26C5E1A5),
            iconSymbol = "general"
        )
    }
}
