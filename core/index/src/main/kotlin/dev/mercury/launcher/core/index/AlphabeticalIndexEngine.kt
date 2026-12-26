package dev.mercury.launcher.core.index

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.HomeConfiguration
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.PrivateSpacePreference
import dev.mercury.launcher.domain.model.ProfileType
import java.text.Normalizer

object TextNormalizer {
    private val combiningMarks = Regex("\\p{Mn}+")

    private val transliterationMap: Map<Char, String> = mapOf(
        'Æ' to "AE", 'æ' to "ae",
        'Œ' to "O", 'œ' to "o",
        'Ø' to "O", 'ø' to "o",
        'Þ' to "T", 'þ' to "t",
        'Ð' to "D", 'ð' to "d",
        'ß' to "ss",
        'Ł' to "L", 'ł' to "l",
        'Đ' to "D", 'đ' to "d",
        'А' to "A", 'а' to "a", 'Б' to "B", 'б' to "b", 'В' to "V", 'в' to "v",
        'Г' to "G", 'г' to "g", 'Д' to "D", 'д' to "d", 'Е' to "E", 'е' to "e",
        'Ж' to "Zh", 'ж' to "zh", 'З' to "Z", 'з' to "z", 'И' to "I", 'и' to "i",
        'Й' to "Y", 'й' to "y", 'К' to "K", 'к' to "k", 'Л' to "L", 'л' to "l",
        'М' to "M", 'м' to "m", 'Н' to "N", 'н' to "n", 'О' to "O", 'о' to "o",
        'П' to "P", 'п' to "p", 'Р' to "R", 'р' to "r", 'С' to "S", 'с' to "s",
        'Т' to "T", 'т' to "t", 'У' to "U", 'у' to "u", 'Ф' to "F", 'ф' to "f",
        'Х' to "Kh", 'х' to "kh", 'Ц' to "Ts", 'ц' to "ts", 'Ч' to "Ch", 'ч' to "ch",
        'Ш' to "Sh", 'ш' to "sh", 'Щ' to "Shch", 'щ' to "shch", 'Ы' to "Y", 'ы' to "y",
        'Э' to "E", 'э' to "e", 'Ю' to "Yu", 'ю' to "yu", 'Я' to "Ya", 'я' to "ya",
        'Α' to "A", 'α' to "a", 'Β' to "B", 'β' to "b", 'Γ' to "G", 'γ' to "g",
        'Δ' to "D", 'δ' to "d", 'Ε' to "E", 'ε' to "e", 'Ζ' to "Z", 'ζ' to "z",
        'Η' to "I", 'η' to "i", 'Θ' to "Th", 'θ' to "th", 'Ι' to "I", 'ι' to "i",
        'Κ' to "K", 'κ' to "k", 'Λ' to "L", 'λ' to "l", 'Μ' to "M", 'μ' to "m",
        'Ν' to "N", 'ν' to "n", 'Ξ' to "X", 'ξ' to "x", 'Ο' to "O", 'ο' to "o",
        'Π' to "P", 'π' to "p", 'Ρ' to "R", 'ρ' to "r", 'Σ' to "S", 'σ' to "s",
        'ς' to "s", 'Τ' to "T", 'τ' to "t", 'Υ' to "Y", 'υ' to "y", 'Φ' to "F", 'φ' to "f",
        'Χ' to "Ch", 'χ' to "ch", 'Ψ' to "Ps", 'ψ' to "ps", 'Ω' to "O", 'ω' to "o",
    )

    fun normalizeForIndex(input: String): String {
        val trimmed = input.trim()
        val sb = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            val mapped = transliterationMap[ch]
            if (mapped != null) {
                sb.append(mapped)
            } else {
                sb.append(ch)
            }
        }
        val decomposed = Normalizer.normalize(sb.toString(), Normalizer.Form.NFD)
        return combiningMarks.replace(decomposed, "")
    }

    fun sectionKey(label: String): Char {
        val normalized = normalizeForIndex(label)
        val first = normalized.firstOrNull()?.uppercaseChar() ?: '#'
        return if (first in 'A'..'Z') first else '#'
    }
}

data class AppSection(
    val key: Char,
    val apps: List<AppEntry>,
)

data class HomeProjection(
    val favorites: List<AppEntry>,
    val popupFolders: List<PopupFolder>,
    val allAppsSections: List<AppSection>,
    val hiddenCount: Int,
)

data class HomeSessionProjection(
    val home: HomeProjection,
    val waveSurface: WaveIndexSurface,
    val showPrivateSpaceEntryPoint: Boolean,
    val privateSpaceHiddenCount: Int,
)

object AlphabeticalIndexEngine {
    fun buildSections(apps: List<AppEntry>): List<AppSection> {
        val visible = apps.filterNot { it.isHidden }
        if (visible.isEmpty()) return emptyList()

        val grouped = visible.groupBy { TextNormalizer.sectionKey(it.effectiveLabel) }
        val sortedKeys = grouped.keys.sortedWith(
            compareBy<Char> { if (it == '#') 1 else 0 }.thenBy { it }
        )

        return sortedKeys.map { sectionChar ->
            val sortedApps = grouped.getValue(sectionChar).sortedWith(
                compareBy<AppEntry> { TextNormalizer.normalizeForIndex(it.effectiveLabel).lowercase() }
                    .thenBy { it.key.toCanonicalId() }
            )
            AppSection(key = sectionChar, apps = sortedApps)
        }
    }
}

object HomeProjectionEngine {
    fun project(
        apps: List<AppEntry>,
        favoriteKeys: List<String>,
        folders: List<PopupFolder>,
    ): HomeProjection {
        val byCanonical = apps.associateBy { it.key.toCanonicalId() }
        val hiddenCount = apps.count { it.isHidden }

        val favorites = favoriteKeys.distinct().mapNotNull { id ->
            byCanonical[id]?.takeUnless { it.isHidden }
        }

        val autoHiddenKeys = folders
            .filter { it.hideMembersFromAllApps }
            .flatMapTo(mutableSetOf()) { it.appKeys }

        val visibleForAllApps = apps.filter { app ->
            !app.isHidden && app.key.toCanonicalId() !in autoHiddenKeys
        }

        val sections = AlphabeticalIndexEngine.buildSections(visibleForAllApps)
        return HomeProjection(
            favorites = favorites,
            popupFolders = folders,
            allAppsSections = sections,
            hiddenCount = hiddenCount,
        )
    }

    /**
     * Applies persistent [HomeConfiguration] renames and hidden keys onto a
     * raw catalog. Config renames win over inline custom labels; config-hidden
     * keys are OR-ed with [AppEntry.isHidden].
     */
    fun applyConfiguration(apps: List<AppEntry>, home: HomeConfiguration): List<AppEntry> =
        apps.map { entry ->
            val canonical = entry.key.toCanonicalId()
            entry.copy(
                customLabel = home.renamedApps[canonical] ?: entry.customLabel,
                isHidden = entry.isHidden || canonical in home.hiddenAppKeys,
            )
        }

    /**
     * Full home/session projection for the active context: applies renames and
     * hidden keys from [home], resolves favorites (the caller supplies the
     * per-profile/posture favorite key order), auto-hides folder members,
     * filters Private Space apps while locked, and flattens the result into
     * the wave-scrollbar surface.
     */
    fun projectSession(
        apps: List<AppEntry>,
        home: HomeConfiguration,
        privateSpace: PrivateSpacePreference = PrivateSpacePreference(),
        favoriteKeys: List<String> = home.favoriteKeys,
    ): HomeSessionProjection {
        val configured = applyConfiguration(apps, home)

        val privateSpaceHiddenCount = if (privateSpace.isLocked) {
            configured.count { it.key.profileType == ProfileType.PRIVATE }
        } else {
            0
        }
        val visible =
            if (privateSpace.isLocked) {
                configured.filterNot { it.key.profileType == ProfileType.PRIVATE }
            } else {
                configured
            }

        val projection = project(visible, favoriteKeys, home.folders)
        return HomeSessionProjection(
            home = projection,
            waveSurface = WaveIndexEngine.build(projection),
            showPrivateSpaceEntryPoint =
                privateSpace.hasPrivateProfile &&
                    !(privateSpace.isLocked && privateSpace.entryPointHiddenWhenLocked),
            privateSpaceHiddenCount = privateSpaceHiddenCount,
        )
    }
}
