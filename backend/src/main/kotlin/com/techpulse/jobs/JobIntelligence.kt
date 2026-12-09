package com.techpulse.jobs

import com.techpulse.ai.ExtractiveSummarizer
import com.techpulse.domain.JobPayload
import com.techpulse.domain.JobPreferences
import com.techpulse.domain.JobRoles
import com.techpulse.pipeline.Text
import java.time.LocalDate

/** Facts extracted deterministically from an official job posting. Unknown => null, never guessed. */
data class JobFacts(
    val officialJobId: String,
    val company: String?,
    val title: String,
    val location: String?,
    val workMode: String?,
    val employmentType: String?,
    val experience: String?,
    val minExperienceYears: Int?,
    val level: String?,               // internship | entry | senior | null
    val graduateProgram: Boolean,
    val eligibility: String?,
    val requiredSkills: List<String>,
    val deadline: LocalDate?,
    val applyUrl: String?,
    val regionIndia: Boolean,
    val worldwideRemote: Boolean,
)

object JobExtractor {
    private val INDIA_PLACES = listOf(
        "india", "bengaluru", "bangalore", "hyderabad", "pune", "mumbai", "chennai", "delhi", "new delhi", "gurgaon",
        "gurugram", "noida", "kolkata", "ahmedabad", "kochi", "trivandrum", "thiruvananthapuram", "coimbatore",
        "jaipur", "indore", "chandigarh", "mysore", "mysuru", "vadodara", "nagpur", "bhubaneswar", "visakhapatnam",
    )
    private val WORLDWIDE = listOf("anywhere", "worldwide", "global", "remote - global", "apac", "asia")

    private val INTERN = Regex("(?i)\\b(intern|internship|co-?op|apprentice(ship)?)\\b")
    private val GRAD = Regex("(?i)\\b(new grad(uate)?|graduate (program|programme|engineer|trainee)|university grad(uate)?|campus|early career|fresher|freshers|recent graduate|class of 20\\d\\d|20\\d\\d batch)\\b")
    private val ENTRY = Regex("(?i)\\b(entry[- ]level|junior|jr\\.?|associate (software|engineer|developer)|engineer i\\b|sde[- ]?(1|i)\\b|level 1|trainee)\\b")
    private val SENIOR = Regex("(?i)\\b(senior|sr\\.?|staff|principal|lead|manager|director|head of|vp|vice president|architect|distinguished|fellow|engineer (ii|iii|iv)\\b|sde[- ]?(2|3|ii|iii)\\b)\\b")

    // "3+ years", "2-4 years", "minimum of 5 years", "at least 1 year" near "experience".
    private val YEARS = Regex("(?i)(?:at least|minimum(?: of)?|min\\.?)?\\s*(\\d{1,2})\\s*(?:\\+|plus)?\\s*(?:-|–|to)?\\s*(\\d{1,2})?\\s*\\+?\\s*years?(?:'|’)?\\s*(?:of)?\\s*(?:[a-z/ -]{0,40})?experience")
    private val ELIGIBILITY_HINT = Regex("(?i)(eligib|b\\.?tech|b\\.?e\\.?\\b|m\\.?tech|bachelor'?s|master'?s|degree in|graduat(e|ing) (in|by)|pursuing|class of 20\\d\\d|20\\d\\d (batch|graduates)|cgpa|work authori[sz]ation|visa sponsorship)")
    private val DEADLINE = Regex("(?i)(?:apply by|application deadline|applications close|last date(?: to apply)?)\\s*[:\\-]?\\s*(\\d{4}-\\d{2}-\\d{2})")

    fun extract(payload: JobPayload, description: String): JobFacts {
        val title = payload.title
        val loc = payload.location
        val locLower = (loc ?: "").lowercase()
        val text = description

        val level = when {
            INTERN.containsMatchIn(title) -> "internship"
            SENIOR.containsMatchIn(title) -> "senior"
            GRAD.containsMatchIn(title) || ENTRY.containsMatchIn(title) -> "entry"
            else -> null
        }
        val yearsMatch = YEARS.find(text)
        val minYears = yearsMatch?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..30 }
        val experience = yearsMatch?.let { m -> snippetAround(text, m.range.first, m.range.last) }
        val eligibility = ELIGIBILITY_HINT.find(text)?.let { m -> snippetAround(text, m.range.first, m.range.last) }
        val skills = ExtractiveSummarizer.SKILLS.filter { Text.containsWord(title + "\n" + text, it) }
        val deadline = DEADLINE.find(text)?.groupValues?.get(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val employment = payload.employmentType

        return JobFacts(
            officialJobId = payload.officialJobId,
            company = payload.company,
            title = title,
            location = loc,
            workMode = payload.workMode,
            employmentType = employment,
            experience = experience,
            minExperienceYears = minYears,
            level = level,
            graduateProgram = GRAD.containsMatchIn(title),
            eligibility = eligibility,
            requiredSkills = skills,
            deadline = deadline ?: payload.deadline?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            applyUrl = payload.applyUrl,
            regionIndia = INDIA_PLACES.any { Text.containsWord(locLower, it) },
            worldwideRemote = payload.workMode == "remote" && (locLower.isBlank() || WORLDWIDE.any { locLower.contains(it) }),
        )
    }

    /** The sentence containing a match, verbatim (bounded), so stated facts are quoted rather than paraphrased. */
    private fun snippetAround(text: String, start: Int, end: Int): String {
        val from = maxOf(text.lastIndexOfAny(charArrayOf('.', '\n', '•'), start).let { if (it < 0) 0 else it + 1 }, start - 160)
        val toIdx = text.indexOfAny(charArrayOf('.', '\n', '•'), end)
        val to = minOf(if (toIdx < 0) text.length else toIdx + 1, end + 160)
        return Text.clean(text.substring(from.coerceAtLeast(0), to.coerceAtMost(text.length))).take(300)
    }
}

data class JobMatch(val matched: Boolean, val score: Int, val reasons: List<String>)

object JobMatcher {
    fun match(f: JobFacts, prefs: JobPreferences, companySlug: String?, description: String): JobMatch {
        if (!prefs.enabled) return JobMatch(false, 0, listOf("job alerts disabled"))
        val reasons = mutableListOf<String>()
        var score = 55
        val title = f.title
        val haystack = title + "\n" + description.take(4000)

        if (prefs.companies.isNotEmpty() && companySlug !in prefs.companies) return no("company not selected")
        if (prefs.excludeKeywords.any { Text.containsWord(haystack, it) }) return no("excluded keyword")
        if (prefs.includeKeywords.isNotEmpty()) {
            if (prefs.includeKeywords.none { Text.containsWord(haystack, it) }) return no("no include keyword")
            score += 5
        }

        // Role family: matched on the title only (descriptions mention many roles).
        if (prefs.roles.isNotEmpty()) {
            val role = prefs.roles.firstOrNull { r -> JobRoles.ROLE_KEYWORDS[r].orEmpty().any { Text.containsWord(title, it) } }
                ?: return no("role does not match")
            reasons += "role:$role"; score += 10
        }

        // Seniority / level.
        val wanted = prefs.levels.toSet()
        val earlyCareer = setOf("internship", "fresher", "graduate_program", "entry")
        when (f.level) {
            "internship" -> if ("internship" !in wanted) return no("internship not wanted") else { reasons += "internship"; score += 15 }
            "senior" -> if ("senior" !in wanted) return no("senior role")
            "entry" -> if (wanted.none { it in setOf("fresher", "graduate_program", "entry") }) return no("entry level not wanted") else { reasons += "early-career"; score += 15 }
            null -> {
                val acceptsUnknown = prefs.includeUnknownLevel || "mid" in wanted || wanted.none { it in earlyCareer }
                if (!acceptsUnknown) return no("seniority unknown")
            }
        }
        if (f.graduateProgram && "graduate_program" in wanted) score += 5

        // Stated experience requirement.
        val maxYears = prefs.maxExperienceYears
        if (maxYears != null && f.minExperienceYears != null && f.minExperienceYears > maxYears) {
            return no("requires ${f.minExperienceYears}+ years")
        }

        // Region.
        val regions = prefs.regions.toSet()
        if ("worldwide" !in regions && regions.isNotEmpty()) {
            val ok = ("india" in regions) && (f.regionIndia || f.worldwideRemote)
            if (!ok) return no("location outside preferred regions")
            if (f.regionIndia) { reasons += "india"; score += 10 }
        }

        // Work mode: unknown modes are not excluded (we do not guess).
        if (f.workMode != null && prefs.workModes.isNotEmpty() && f.workMode !in prefs.workModes) return no("work mode ${f.workMode}")

        return JobMatch(true, score.coerceAtMost(100), reasons)
    }

    private fun no(reason: String) = JobMatch(false, 0, listOf(reason))
}
