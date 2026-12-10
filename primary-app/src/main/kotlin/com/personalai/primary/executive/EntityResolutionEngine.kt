package com.personalai.primary.executive

import com.personalai.primary.data.db.AliasMatchType
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationEntityLinkEntity
import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.EntityAliasEntity
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.EntityNodeType
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MeetingParticipantEntity
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.data.db.VoiceProfileEntity
import com.personalai.primary.memory.EntityHygiene
import com.personalai.primary.memory.MemorySearchEngine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Pure JVM name canonicalizer & conservative entity deduplicator.
 * Never merges distinct people sharing only a first name unless organization disambiguates.
 */
object EntityNormalizer {

    private val PERSON_HONORIFICS = setOf(
        "mr", "mrs", "ms", "miss", "dr", "prof", "shri", "smt", "adv", "ca", "er", "sir", "madam", "ji"
    )

    private val COMPANY_SUFFIX_PATTERN = Regex(
        """(?:\s*[.,]?\s+(?:technologies\s+private\s+limited|private\s+limited|pvt\.?\s*ltd\.?|limited|ltd\.?|inc\.?|llc|llp|corp\.?|corporation|co\.?))+$""",
        RegexOption.IGNORE_CASE
    )

    private val NON_NAME_STOPWORDS = setOf(
        "i", "me", "my", "we", "our", "us", "you", "your", "he", "him", "she", "her", "they", "them",
        "it", "this", "that", "these", "those", "someone", "anyone", "everyone", "nobody", "unknown",
        "today", "tomorrow", "yesterday", "monday", "tuesday", "wednesday", "thursday", "friday",
        "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july",
        "august", "september", "october", "november", "december", "rupees", "crore", "lakh",
        "million", "billion", "dollar", "dollars", "founder", "investor", "client", "company",
        "meeting", "general", "strategy", "team", "india", "kal", "aaj", "parso", "principal"
    )

    fun isJunkName(raw: String): Boolean {
        val clean = raw.trim().replace(Regex("""[.,!?;:'"()]+"""), "")
        if (clean.length < 2) return true
        val lower = clean.lowercase()
        if (lower.all { it.isDigit() }) return true
        if (lower in NON_NAME_STOPWORDS) return true
        if (lower in EntityHygiene.JUNK_NORMALIZED_NAMES) return true
        return false
    }

    fun normalizePersonName(raw: String): String {
        val tokens = raw.trim()
            .replace(".", " ")
            .replace(Regex("""\s+"""), " ")
            .split(" ")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        while (tokens.size > 1 && tokens.first() in PERSON_HONORIFICS) {
            tokens.removeAt(0)
        }
        while (tokens.size > 1 && tokens.last() in PERSON_HONORIFICS) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens.joinToString(" ")
    }

    fun cleanDisplayPersonName(raw: String): String {
        val norm = normalizePersonName(raw)
        if (norm.isEmpty()) return raw.trim()
        return norm.split(" ").joinToString(" ") { w ->
            w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    fun normalizeCompanyName(raw: String): String {
        val stripped = raw.trim()
            .replace(COMPANY_SUFFIX_PATTERN, "")
            .replace(Regex("""[.,]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .lowercase()
        return stripped.ifBlank { raw.trim().lowercase() }
    }

    fun resolveBestPersonMatch(
        candidateName: String,
        candidateOrg: String,
        existing: List<PersonEntity>
    ): PersonEntity? {
        if (existing.isEmpty() || isJunkName(candidateName)) return null
        val norm = normalizePersonName(candidateName)
        if (norm.isBlank()) return null

        // 1. Exact normalized match
        existing.firstOrNull { it.normalizedName == norm }?.let { return it }

        val candOrgNorm = candidateOrg.trim().takeIf { it.isNotEmpty() }?.let(::normalizeCompanyName)

        // 2. Same organization + same first token disambiguates short mentions like "Rahul" vs "Rahul Sharma"
        val candTokens = norm.split(" ").filter { it.isNotEmpty() }
        if (candTokens.size == 1) {
            val first = candTokens[0]
            val prefixMatches = existing.filter { p ->
                val pFirst = p.normalizedName.split(" ").firstOrNull()
                pFirst == first
            }
            if (prefixMatches.size == 1) {
                // Single unique match only if candidateOrg is blank OR agrees with stored org
                val candidate = prefixMatches[0]
                if (candOrgNorm == null ||
                    candidate.organization.isBlank() ||
                    normalizeCompanyName(candidate.organization) == candOrgNorm
                ) {
                    return candidate
                }
            } else if (prefixMatches.size > 1 && candOrgNorm != null) {
                val orgMatch = prefixMatches.filter {
                    it.organization.isNotBlank() && normalizeCompanyName(it.organization) == candOrgNorm
                }
                if (orgMatch.size == 1) return orgMatch[0]
            }
            return null
        }

        // 3. Conservative fuzzy match (edit distance <= 1 for longer full names)
        if (norm.length >= 6) {
            val fuzzy = existing.filter { p ->
                p.normalizedName.length >= 6 &&
                    levenshtein(p.normalizedName, norm) <= 1 &&
                    (candOrgNorm == null || p.organization.isBlank() || normalizeCompanyName(p.organization) == candOrgNorm)
            }
            if (fuzzy.size == 1) return fuzzy[0]
        }
        return null
    }

    fun resolveBestCompanyMatch(
        candidateName: String,
        existing: List<CompanyEntity>
    ): CompanyEntity? {
        if (existing.isEmpty() || isJunkName(candidateName)) return null
        val norm = normalizeCompanyName(candidateName)
        if (norm.isBlank()) return null

        existing.firstOrNull { it.normalizedName == norm }?.let { return it }

        if (norm.length >= 6) {
            val fuzzy = existing.filter { c ->
                c.normalizedName.length >= 6 && levenshtein(c.normalizedName, norm) <= 1
            }
            if (fuzzy.size == 1) return fuzzy[0]
        }
        return null
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = i - 1
            dp[0] = i
            for (j in 1..b.length) {
                val cur = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = cur
            }
        }
        return dp[b.length]
    }
}

@Singleton
class EntityResolutionEngine @Inject constructor(
    private val graphDao: ExecutiveGraphDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val memoryDao: MemoryDao,
    private val searchEngine: MemorySearchEngine
) {

    suspend fun resolveOrUpsertPerson(
        draft: PersonDraft,
        sessionId: String? = null,
        transcriptId: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        snippet: String = draft.quoteText
    ): PersonEntity? {
        val rawName = draft.name.trim()
        if (EntityNormalizer.isJunkName(rawName)) return null
        val norm = EntityNormalizer.normalizePersonName(rawName)
        if (norm.isBlank()) return null

        val now = System.currentTimeMillis()
        val aliasHit = graphDao.findAlias(EntityKind.PERSON, norm)?.let { graphDao.getPersonById(it.entityId) }
        val existing = aliasHit ?: EntityNormalizer.resolveBestPersonMatch(
            candidateName = rawName,
            candidateOrg = draft.organization,
            existing = graphDao.getAllPeople()
        )

        val linkedCompany = if (draft.organization.isNotBlank() && !EntityNormalizer.isJunkName(draft.organization)) {
            resolveOrUpsertCompany(
                draft = CompanyDraft(
                    name = draft.organization.trim(),
                    quoteText = draft.quoteText,
                    confidence = draft.confidence
                ),
                sessionId = sessionId,
                transcriptId = transcriptId,
                timestampMs = timestampMs,
                snippet = snippet
            )
        } else null

        val matchedVoice = existing?.voiceProfileId?.let { speakerMeetingDao.getVoiceProfile(it) }
            ?: speakerMeetingDao.getAllVoiceProfiles().firstOrNull {
                EntityNormalizer.normalizePersonName(it.displayName) == norm
            }

        val resolved: PersonEntity = if (existing != null) {
            val keepExistingCanonical = existing.verificationStatus == VerificationStatus.USER_VERIFIED ||
                existing.canonicalName.length >= rawName.length
            val updatedCanonical = if (keepExistingCanonical) existing.canonicalName else EntityNormalizer.cleanDisplayPersonName(rawName)
            val updated = existing.copy(
                canonicalName = updatedCanonical,
                normalizedName = EntityNormalizer.normalizePersonName(updatedCanonical),
                primaryCompanyId = existing.primaryCompanyId ?: linkedCompany?.companyId,
                organization = existing.organization.ifBlank { linkedCompany?.canonicalName ?: draft.organization.trim() },
                designation = existing.designation.ifBlank { draft.designation.trim() },
                roleLabel = existing.roleLabel.ifBlank { draft.roleLabel.trim() },
                relationshipToPrincipal = existing.relationshipToPrincipal.ifBlank { draft.relationshipToPrincipal.trim() },
                contactAssociation = existing.contactAssociation.ifBlank { draft.contactAssociation.trim() },
                voiceProfileId = existing.voiceProfileId ?: matchedVoice?.profileId,
                isPrincipal = existing.isPrincipal || matchedVoice?.isPrincipal == true || norm == "principal",
                mentionCount = existing.mentionCount + 1,
                lastInteractionAtMs = maxOf(existing.lastInteractionAtMs, timestampMs),
                updatedAtMs = now
            )
            graphDao.upsertPerson(updated)
            updated
        } else {
            val canonical = EntityNormalizer.cleanDisplayPersonName(rawName)
            val created = PersonEntity(
                personId = "per_${UUID.randomUUID()}",
                canonicalName = canonical,
                normalizedName = EntityNormalizer.normalizePersonName(canonical),
                primaryCompanyId = linkedCompany?.companyId,
                organization = linkedCompany?.canonicalName ?: draft.organization.trim(),
                designation = draft.designation.trim(),
                roleLabel = draft.roleLabel.trim(),
                relationshipToPrincipal = draft.relationshipToPrincipal.trim(),
                contactAssociation = draft.contactAssociation.trim(),
                voiceProfileId = matchedVoice?.profileId,
                isPrincipal = matchedVoice?.isPrincipal == true || norm == "principal",
                mentionCount = 1,
                firstSeenAtMs = timestampMs,
                lastInteractionAtMs = timestampMs,
                verificationStatus = VerificationStatus.EXTRACTED,
                createdAtMs = now,
                updatedAtMs = now
            )
            graphDao.upsertPerson(created)
            created
        }

        ensureAlias(EntityKind.PERSON, resolved.personId, rawName, norm, AliasMatchType.EXACT, now)
        ensureAlias(EntityKind.PERSON, resolved.personId, resolved.canonicalName, resolved.normalizedName, AliasMatchType.EXACT, now)

        if (linkedCompany != null) {
            val desigLower = "${draft.designation} ${draft.roleLabel}".lowercase()
            val relType = when {
                desigLower.contains("co-founder") -> RelationshipType.CO_FOUNDER
                desigLower.contains("founder") || desigLower.contains("ceo") -> RelationshipType.FOUNDER_OF
                desigLower.contains("investor") -> RelationshipType.INVESTOR_IN
                desigLower.contains("advisor") -> RelationshipType.ADVISOR_TO
                else -> RelationshipType.WORKS_AT
            }
            upsertResolvedRelationship(
                fromType = EntityKind.PERSON,
                fromId = resolved.personId,
                fromName = resolved.canonicalName,
                toType = EntityKind.COMPANY,
                toId = linkedCompany.companyId,
                toName = linkedCompany.canonicalName,
                relationshipType = relType,
                description = draft.designation.ifBlank { relType.name.replace('_', ' ').lowercase() },
                sessionId = sessionId,
                transcriptId = transcriptId,
                confidence = draft.confidence,
                quoteText = snippet,
                timestampMs = timestampMs
            )
        }

        if (sessionId != null) {
            recordConversationLink(EntityKind.PERSON, resolved.personId, sessionId, transcriptId, timestampMs, snippet)
        }
        runCatching {
            searchEngine.indexExecutiveRecord(
                EmbeddingOwnerType.PERSON,
                resolved.personId,
                "${resolved.canonicalName} ${resolved.designation} ${resolved.organization} ${resolved.relationshipToPrincipal} ${resolved.notes}".trim()
            )
        }
        return resolved
    }

    suspend fun resolveOrUpsertCompany(
        draft: CompanyDraft,
        sessionId: String? = null,
        transcriptId: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        snippet: String = draft.quoteText
    ): CompanyEntity? {
        val rawName = draft.name.trim()
        if (EntityNormalizer.isJunkName(rawName)) return null
        val norm = EntityNormalizer.normalizeCompanyName(rawName)
        if (norm.isBlank()) return null

        val now = System.currentTimeMillis()
        val aliasHit = graphDao.findAlias(EntityKind.COMPANY, norm)?.let { graphDao.getCompanyById(it.entityId) }
        val existing = aliasHit ?: EntityNormalizer.resolveBestCompanyMatch(rawName, graphDao.getAllCompanies())

        val resolved = if (existing != null) {
            val updated = existing.copy(
                canonicalName = if (existing.verificationStatus == VerificationStatus.USER_VERIFIED) existing.canonicalName else existing.canonicalName,
                industry = existing.industry.ifBlank { draft.industry.trim() },
                businessModel = existing.businessModel.ifBlank { draft.businessModel.trim() },
                productsSummary = existing.productsSummary.ifBlank { draft.productsSummary.trim() },
                revenueSummary = mergeSummaryField(existing.revenueSummary, draft.revenueSummary),
                valuationSummary = mergeSummaryField(existing.valuationSummary, draft.valuationSummary),
                mentionCount = existing.mentionCount + 1,
                lastMentionedAtMs = maxOf(existing.lastMentionedAtMs, timestampMs),
                updatedAtMs = now
            )
            graphDao.upsertCompany(updated)
            updated
        } else {
            val created = CompanyEntity(
                companyId = "comp_${UUID.randomUUID()}",
                canonicalName = rawName.trim().trimEnd(',', '.'),
                normalizedName = norm,
                industry = draft.industry.trim(),
                businessModel = draft.businessModel.trim(),
                productsSummary = draft.productsSummary.trim(),
                revenueSummary = draft.revenueSummary.trim(),
                valuationSummary = draft.valuationSummary.trim(),
                mentionCount = 1,
                firstSeenAtMs = timestampMs,
                lastMentionedAtMs = timestampMs,
                verificationStatus = VerificationStatus.EXTRACTED,
                createdAtMs = now,
                updatedAtMs = now
            )
            graphDao.upsertCompany(created)
            created
        }

        val rawLower = rawName.lowercase()
        val matchType = if (rawLower != norm) AliasMatchType.LEGAL_SUFFIX else AliasMatchType.EXACT
        ensureAlias(EntityKind.COMPANY, resolved.companyId, rawName, norm, matchType, now)
        ensureAlias(EntityKind.COMPANY, resolved.companyId, resolved.canonicalName, resolved.normalizedName, AliasMatchType.EXACT, now)

        if (sessionId != null) {
            recordConversationLink(EntityKind.COMPANY, resolved.companyId, sessionId, transcriptId, timestampMs, snippet)
        }
        runCatching {
            searchEngine.indexExecutiveRecord(
                EmbeddingOwnerType.COMPANY,
                resolved.companyId,
                "${resolved.canonicalName} ${resolved.industry} ${resolved.businessModel} ${resolved.productsSummary} ${resolved.revenueSummary} ${resolved.valuationSummary}".trim()
            )
        }
        return resolved
    }

    suspend fun upsertRelationship(
        draft: RelationshipDraft,
        sessionId: String? = null,
        transcriptId: String? = null,
        timestampMs: Long = System.currentTimeMillis()
    ): RelationshipEntity? {
        if (EntityNormalizer.isJunkName(draft.fromName) || EntityNormalizer.isJunkName(draft.toName)) return null
        val (fromId, fromCanonical) = resolveEntityRef(draft.fromType, draft.fromName, sessionId, transcriptId, timestampMs, draft.quoteText)
            ?: return null
        val (toId, toCanonical) = resolveEntityRef(draft.toType, draft.toName, sessionId, transcriptId, timestampMs, draft.quoteText)
            ?: return null
        if (draft.fromType == draft.toType && fromId == toId) return null

        return upsertResolvedRelationship(
            fromType = draft.fromType,
            fromId = fromId,
            fromName = fromCanonical,
            toType = draft.toType,
            toId = toId,
            toName = toCanonical,
            relationshipType = draft.relationshipType,
            description = draft.description,
            sessionId = sessionId,
            transcriptId = transcriptId,
            confidence = draft.confidence,
            quoteText = draft.quoteText,
            timestampMs = timestampMs
        )
    }

    suspend fun mergePeople(sourcePersonId: String, targetPersonId: String): Result<PersonEntity> = runCatching {
        require(sourcePersonId != targetPersonId) { "Cannot merge a person with themselves." }
        val source = graphDao.getPersonById(sourcePersonId) ?: error("Source person not found.")
        val target = graphDao.getPersonById(targetPersonId) ?: error("Target person not found.")
        val now = System.currentTimeMillis()

        val merged = target.copy(
            primaryCompanyId = target.primaryCompanyId ?: source.primaryCompanyId,
            organization = target.organization.ifBlank { source.organization },
            designation = target.designation.ifBlank { source.designation },
            roleLabel = target.roleLabel.ifBlank { source.roleLabel },
            relationshipToPrincipal = target.relationshipToPrincipal.ifBlank { source.relationshipToPrincipal },
            contactAssociation = target.contactAssociation.ifBlank { source.contactAssociation },
            voiceProfileId = target.voiceProfileId ?: source.voiceProfileId,
            isPrincipal = target.isPrincipal || source.isPrincipal,
            notes = listOf(target.notes, source.notes).filter { it.isNotBlank() }.distinct().joinToString("\n"),
            mentionCount = target.mentionCount + source.mentionCount,
            firstSeenAtMs = minOf(target.firstSeenAtMs, source.firstSeenAtMs),
            lastInteractionAtMs = maxOf(target.lastInteractionAtMs, source.lastInteractionAtMs),
            verificationStatus = VerificationStatus.USER_VERIFIED,
            updatedAtMs = now
        )
        graphDao.upsertPerson(merged)
        graphDao.reassignAliases(EntityKind.PERSON, sourcePersonId, targetPersonId)
        ensureAlias(EntityKind.PERSON, targetPersonId, source.canonicalName, source.normalizedName, AliasMatchType.USER_MERGED, now)
        graphDao.reassignRelationshipsFrom(EntityKind.PERSON, sourcePersonId, targetPersonId, merged.canonicalName, now)
        graphDao.reassignRelationshipsTo(EntityKind.PERSON, sourcePersonId, targetPersonId, merged.canonicalName, now)
        graphDao.deleteSelfRelationships()
        graphDao.reassignLinks(EntityKind.PERSON, sourcePersonId, targetPersonId)
        graphDao.deletePerson(sourcePersonId)

        runCatching {
            searchEngine.indexExecutiveRecord(
                EmbeddingOwnerType.PERSON,
                merged.personId,
                "${merged.canonicalName} ${merged.designation} ${merged.organization} ${merged.relationshipToPrincipal} ${merged.notes}".trim()
            )
        }
        merged
    }

    suspend fun mergeCompanies(sourceCompanyId: String, targetCompanyId: String): Result<CompanyEntity> = runCatching {
        require(sourceCompanyId != targetCompanyId) { "Cannot merge a company with itself." }
        val source = graphDao.getCompanyById(sourceCompanyId) ?: error("Source company not found.")
        val target = graphDao.getCompanyById(targetCompanyId) ?: error("Target company not found.")
        val now = System.currentTimeMillis()

        val merged = target.copy(
            industry = target.industry.ifBlank { source.industry },
            businessModel = target.businessModel.ifBlank { source.businessModel },
            productsSummary = target.productsSummary.ifBlank { source.productsSummary },
            revenueSummary = mergeSummaryField(target.revenueSummary, source.revenueSummary),
            valuationSummary = mergeSummaryField(target.valuationSummary, source.valuationSummary),
            notes = listOf(target.notes, source.notes).filter { it.isNotBlank() }.distinct().joinToString("\n"),
            mentionCount = target.mentionCount + source.mentionCount,
            firstSeenAtMs = minOf(target.firstSeenAtMs, source.firstSeenAtMs),
            lastMentionedAtMs = maxOf(target.lastMentionedAtMs, source.lastMentionedAtMs),
            verificationStatus = VerificationStatus.USER_VERIFIED,
            updatedAtMs = now
        )
        graphDao.upsertCompany(merged)
        graphDao.reassignPeopleCompany(sourceCompanyId, targetCompanyId, merged.canonicalName, now)
        graphDao.reassignAliases(EntityKind.COMPANY, sourceCompanyId, targetCompanyId)
        ensureAlias(EntityKind.COMPANY, targetCompanyId, source.canonicalName, source.normalizedName, AliasMatchType.USER_MERGED, now)
        graphDao.reassignRelationshipsFrom(EntityKind.COMPANY, sourceCompanyId, targetCompanyId, merged.canonicalName, now)
        graphDao.reassignRelationshipsTo(EntityKind.COMPANY, sourceCompanyId, targetCompanyId, merged.canonicalName, now)
        graphDao.deleteSelfRelationships()
        graphDao.reassignLinks(EntityKind.COMPANY, sourceCompanyId, targetCompanyId)
        graphDao.deleteCompany(sourceCompanyId)

        runCatching {
            searchEngine.indexExecutiveRecord(
                EmbeddingOwnerType.COMPANY,
                merged.companyId,
                "${merged.canonicalName} ${merged.industry} ${merged.businessModel} ${merged.productsSummary} ${merged.revenueSummary} ${merged.valuationSummary}".trim()
            )
        }
        merged
    }

    suspend fun syncVoiceProfileToPerson(profile: VoiceProfileEntity): PersonEntity? {
        val norm = EntityNormalizer.normalizePersonName(profile.displayName)
        if (norm.isBlank()) return null
        val byVoice = graphDao.findPersonByVoiceProfileId(profile.profileId)
        val existing = byVoice ?: EntityNormalizer.resolveBestPersonMatch(profile.displayName, profile.organization, graphDao.getAllPeople())
        val now = System.currentTimeMillis()
        val company = if (profile.organization.isNotBlank()) {
            resolveOrUpsertCompany(CompanyDraft(name = profile.organization), timestampMs = profile.createdAtMs)
        } else null

        val saved = if (existing != null) {
            existing.copy(
                canonicalName = profile.displayName.trim(),
                normalizedName = norm,
                primaryCompanyId = existing.primaryCompanyId ?: company?.companyId,
                organization = existing.organization.ifBlank { profile.organization },
                designation = existing.designation.ifBlank { profile.designation },
                voiceProfileId = profile.profileId,
                isPrincipal = existing.isPrincipal || profile.isPrincipal,
                updatedAtMs = now
            )
        } else {
            PersonEntity(
                personId = profile.personId.ifBlank { "per_${UUID.randomUUID()}" },
                canonicalName = profile.displayName.trim(),
                normalizedName = norm,
                primaryCompanyId = company?.companyId,
                organization = profile.organization,
                designation = profile.designation,
                voiceProfileId = profile.profileId,
                isPrincipal = profile.isPrincipal,
                mentionCount = 1,
                firstSeenAtMs = profile.createdAtMs,
                lastInteractionAtMs = profile.updatedAtMs,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                createdAtMs = profile.createdAtMs,
                updatedAtMs = now
            )
        }
        graphDao.upsertPerson(saved)
        ensureAlias(EntityKind.PERSON, saved.personId, saved.canonicalName, saved.normalizedName, AliasMatchType.EXACT, now)
        return saved
    }

    suspend fun syncMeetingParticipantsToPeople(sessionId: String, participants: List<MeetingParticipantEntity>) {
        for (p in participants) {
            resolveOrUpsertPerson(
                draft = PersonDraft(
                    name = p.displayName,
                    organization = p.organization,
                    designation = p.designation,
                    roleLabel = if (p.isPrincipal) "Principal" else "Meeting Participant"
                ),
                sessionId = sessionId,
                transcriptId = null,
                timestampMs = p.createdAtMs,
                snippet = "Participant in meeting"
            )
        }
    }

    suspend fun backfillFromExistingVault(): Int {
        var touched = 0
        for (vp in speakerMeetingDao.getAllVoiceProfiles()) {
            if (syncVoiceProfileToPerson(vp) != null) touched++
        }
        for (c in executiveDao.getAllCommitments(250)) {
            if (!c.ownerName.equals("Principal", ignoreCase = true) && !c.ownerName.equals("Unknown", ignoreCase = true)) {
                if (resolveOrUpsertPerson(PersonDraft(name = c.ownerName), c.sessionId, c.sourceTranscriptId, c.createdAtMs, c.actionText) != null) touched++
            }
            c.recipientName?.takeIf { it.isNotBlank() }?.let { rec ->
                if (resolveOrUpsertPerson(PersonDraft(name = rec), c.sessionId, c.sourceTranscriptId, c.createdAtMs, c.actionText) != null) touched++
            }
        }
        for (o in executiveDao.getAllOpportunities(200)) {
            o.relatedEntityName?.takeIf { !EntityNormalizer.isJunkName(it) }?.let { name ->
                if (resolveOrUpsertCompany(CompanyDraft(name = name), o.sessionId, o.sourceTranscriptId, o.createdAtMs, o.description) != null) touched++
            }
        }
        for (f in executiveDao.getAllFinancialRecords(200)) {
            f.relatedEntityName?.takeIf { !EntityNormalizer.isJunkName(it) }?.let { name ->
                val summaryTag = "${f.rawAmountText} (${f.statementKind.name.lowercase()})"
                val draft = CompanyDraft(
                    name = name,
                    revenueSummary = if (f.metricType == com.personalai.primary.data.db.FinancialMetricType.REVENUE) summaryTag else "",
                    valuationSummary = if (f.metricType == com.personalai.primary.data.db.FinancialMetricType.VALUATION) summaryTag else ""
                )
                if (resolveOrUpsertCompany(draft, f.sessionId, f.sourceTranscriptId, f.createdAtMs, f.originalStatement) != null) touched++
            }
        }
        for (m in memoryDao.getActiveMemories(300)) {
            if (m.entitiesCsv.isBlank()) continue
            val names = m.entitiesCsv.split(",").map { it.trim() }.filter { !EntityNormalizer.isJunkName(it) }
            for (name in names) {
                val inferred = com.personalai.primary.ai.llm.LlmJsonHelper.inferEntityType(name, m.content)
                when (inferred) {
                    EntityNodeType.PERSON -> if (resolveOrUpsertPerson(PersonDraft(name = name), m.sessionId, m.sourceTranscriptId, m.sourceTimestampMs, m.content) != null) touched++
                    EntityNodeType.ORGANIZATION -> if (resolveOrUpsertCompany(CompanyDraft(name = name), m.sessionId, m.sourceTranscriptId, m.sourceTimestampMs, m.content) != null) touched++
                    else -> Unit
                }
            }
        }
        return touched
    }

    private suspend fun resolveEntityRef(
        kind: EntityKind,
        name: String,
        sessionId: String?,
        transcriptId: String?,
        timestampMs: Long,
        quoteText: String
    ): Pair<String, String>? = when (kind) {
        EntityKind.PERSON -> resolveOrUpsertPerson(PersonDraft(name = name, quoteText = quoteText), sessionId, transcriptId, timestampMs, quoteText)
            ?.let { it.personId to it.canonicalName }
        EntityKind.COMPANY -> resolveOrUpsertCompany(CompanyDraft(name = name, quoteText = quoteText), sessionId, transcriptId, timestampMs, quoteText)
            ?.let { it.companyId to it.canonicalName }
        else -> null
    }

    private suspend fun upsertResolvedRelationship(
        fromType: EntityKind,
        fromId: String,
        fromName: String,
        toType: EntityKind,
        toId: String,
        toName: String,
        relationshipType: RelationshipType,
        description: String,
        sessionId: String?,
        transcriptId: String?,
        confidence: Float,
        quoteText: String,
        timestampMs: Long
    ): RelationshipEntity {
        val existing = graphDao.findExactRelationship(fromType, fromId, toType, toId, relationshipType)
        val now = System.currentTimeMillis()
        val rel = if (existing != null) {
            existing.copy(
                description = existing.description.ifBlank { description.trim() },
                confidence = maxOf(existing.confidence, confidence),
                updatedAtMs = now
            )
        } else {
            RelationshipEntity(
                relationshipId = "rel_${UUID.randomUUID()}",
                fromEntityType = fromType,
                fromEntityId = fromId,
                fromEntityName = fromName,
                toEntityType = toType,
                toEntityId = toId,
                toEntityName = toName,
                relationshipType = relationshipType,
                description = description.trim(),
                sessionId = sessionId,
                sourceTranscriptId = transcriptId,
                confidence = confidence,
                verificationStatus = VerificationStatus.EXTRACTED,
                createdAtMs = now,
                updatedAtMs = now
            )
        }
        graphDao.upsertRelationship(rel)
        if (sessionId != null && quoteText.isNotBlank()) {
            executiveDao.insertEvidence(
                listOf(
                    EvidenceReferenceEntity(
                        evidenceId = UUID.randomUUID().toString(),
                        ownerType = EvidenceOwnerType.RELATIONSHIP,
                        ownerId = rel.relationshipId,
                        sessionId = sessionId,
                        transcriptId = transcriptId,
                        timestampStartMs = timestampMs,
                        timestampEndMs = timestampMs,
                        quoteText = quoteText.trim(),
                        confidence = confidence,
                        verificationStatus = VerificationStatus.EXTRACTED,
                        createdAtMs = now
                    )
                )
            )
        }
        return rel
    }

    private suspend fun ensureAlias(
        kind: EntityKind,
        entityId: String,
        rawText: String,
        normalizedAlias: String,
        matchType: AliasMatchType,
        nowMs: Long
    ) {
        if (normalizedAlias.isBlank()) return
        val existing = graphDao.findAlias(kind, normalizedAlias)
        if (existing == null) {
            graphDao.upsertAlias(
                EntityAliasEntity(
                    aliasId = UUID.randomUUID().toString(),
                    entityType = kind,
                    entityId = entityId,
                    aliasText = rawText.trim(),
                    normalizedAlias = normalizedAlias,
                    matchType = matchType,
                    createdAtMs = nowMs
                )
            )
        }
    }

    private suspend fun recordConversationLink(
        kind: EntityKind,
        entityId: String,
        sessionId: String,
        transcriptId: String?,
        timestampMs: Long,
        snippet: String
    ) {
        if (graphDao.findLinkForTranscript(kind, entityId, sessionId, transcriptId) != null) return
        graphDao.upsertConversationLink(
            ConversationEntityLinkEntity(
                linkId = UUID.randomUUID().toString(),
                sessionId = sessionId,
                transcriptId = transcriptId,
                entityType = kind,
                entityId = entityId,
                mentionTimestampMs = timestampMs,
                snippet = snippet.take(240)
            )
        )
    }

    private fun mergeSummaryField(existing: String, incoming: String): String {
        val inc = incoming.trim()
        if (inc.isBlank()) return existing
        if (existing.isBlank()) return inc
        if (existing.contains(inc, ignoreCase = true)) return existing
        return "$existing; $inc".take(260)
    }
}
