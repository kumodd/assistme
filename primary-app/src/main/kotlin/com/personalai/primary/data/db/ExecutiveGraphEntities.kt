package com.personalai.primary.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

enum class EntityKind {
    PERSON,
    COMPANY,
    PROJECT,
    OTHER
}

enum class RelationshipType {
    FOUNDER_OF,
    WORKS_AT,
    INVESTOR_IN,
    ADVISOR_TO,
    CLIENT_OF,
    PARTNER_OF,
    CO_FOUNDER,
    INTRODUCED_BY,
    DISCUSSED_WITH,
    MENTIONED_WITH,
    OTHER
}

enum class AliasMatchType {
    EXACT,
    ABBREVIATION,
    NICKNAME,
    LEGAL_SUFFIX,
    USER_MERGED
}

@Entity(
    tableName = "people",
    indices = [
        Index(value = ["normalizedName"]),
        Index(value = ["primaryCompanyId"]),
        Index(value = ["voiceProfileId"]),
        Index(value = ["lastInteractionAtMs"])
    ]
)
data class PersonEntity(
    @PrimaryKey val personId: String,
    val canonicalName: String,
    val normalizedName: String,
    val primaryCompanyId: String? = null,
    val organization: String = "",
    val designation: String = "",
    val roleLabel: String = "",
    val relationshipToPrincipal: String = "",
    val contactAssociation: String = "",
    val voiceProfileId: String? = null,
    val isPrincipal: Boolean = false,
    val notes: String = "",
    val mentionCount: Int = 1,
    val firstSeenAtMs: Long,
    val lastInteractionAtMs: Long,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "companies",
    indices = [
        Index(value = ["normalizedName"]),
        Index(value = ["industry"]),
        Index(value = ["lastMentionedAtMs"])
    ]
)
data class CompanyEntity(
    @PrimaryKey val companyId: String,
    val canonicalName: String,
    val normalizedName: String,
    val industry: String = "",
    val businessModel: String = "",
    val productsSummary: String = "",
    val revenueSummary: String = "",
    val valuationSummary: String = "",
    val notes: String = "",
    val mentionCount: Int = 1,
    val firstSeenAtMs: Long,
    val lastMentionedAtMs: Long,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "relationships",
    indices = [
        Index(value = ["fromEntityType", "fromEntityId"]),
        Index(value = ["toEntityType", "toEntityId"]),
        Index(value = ["relationshipType"]),
        Index(value = ["sourceTranscriptId"])
    ]
)
data class RelationshipEntity(
    @PrimaryKey val relationshipId: String,
    val fromEntityType: EntityKind,
    val fromEntityId: String,
    val fromEntityName: String,
    val toEntityType: EntityKind,
    val toEntityId: String,
    val toEntityName: String,
    val relationshipType: RelationshipType,
    val description: String = "",
    val sessionId: String? = null,
    val sourceTranscriptId: String? = null,
    val confidence: Float = 0.75f,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "entity_aliases",
    indices = [
        Index(value = ["entityType", "normalizedAlias"], unique = true),
        Index(value = ["entityType", "entityId"])
    ]
)
data class EntityAliasEntity(
    @PrimaryKey val aliasId: String,
    val entityType: EntityKind,
    val entityId: String,
    val aliasText: String,
    val normalizedAlias: String,
    val matchType: AliasMatchType = AliasMatchType.EXACT,
    val createdAtMs: Long
)

@Entity(
    tableName = "conversation_entity_links",
    indices = [
        Index(value = ["entityType", "entityId", "mentionTimestampMs"]),
        Index(value = ["sessionId"]),
        Index(value = ["transcriptId"])
    ]
)
data class ConversationEntityLinkEntity(
    @PrimaryKey val linkId: String,
    val sessionId: String,
    val transcriptId: String? = null,
    val entityType: EntityKind,
    val entityId: String,
    val mentionTimestampMs: Long,
    val snippet: String = ""
)

@Dao
interface ExecutiveGraphDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPerson(person: PersonEntity)

    @Query("SELECT * FROM people ORDER BY isPrincipal DESC, lastInteractionAtMs DESC, canonicalName COLLATE NOCASE ASC")
    fun observeAllPeople(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people ORDER BY isPrincipal DESC, lastInteractionAtMs DESC, canonicalName COLLATE NOCASE ASC")
    suspend fun getAllPeople(): List<PersonEntity>

    @Query("SELECT * FROM people WHERE personId = :personId LIMIT 1")
    suspend fun getPersonById(personId: String): PersonEntity?

    @Query("SELECT * FROM people WHERE normalizedName = :normalizedName LIMIT 1")
    suspend fun findPersonByNormalizedName(normalizedName: String): PersonEntity?

    @Query("SELECT * FROM people WHERE voiceProfileId = :voiceProfileId LIMIT 1")
    suspend fun findPersonByVoiceProfileId(voiceProfileId: String): PersonEntity?

    @Query(
        """
        SELECT * FROM people
        WHERE canonicalName LIKE '%' || :query || '%'
           OR organization LIKE '%' || :query || '%'
           OR designation LIKE '%' || :query || '%'
           OR relationshipToPrincipal LIKE '%' || :query || '%'
        ORDER BY isPrincipal DESC, lastInteractionAtMs DESC
        LIMIT :limit
        """
    )
    suspend fun searchPeople(query: String, limit: Int = 80): List<PersonEntity>

    @Query("SELECT * FROM people WHERE primaryCompanyId = :companyId ORDER BY canonicalName COLLATE NOCASE ASC")
    suspend fun getPeopleByCompany(companyId: String): List<PersonEntity>

    @Query("DELETE FROM people WHERE personId = :personId")
    suspend fun deletePerson(personId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompany(company: CompanyEntity)

    @Query("SELECT * FROM companies ORDER BY lastMentionedAtMs DESC, canonicalName COLLATE NOCASE ASC")
    fun observeAllCompanies(): Flow<List<CompanyEntity>>

    @Query("SELECT * FROM companies ORDER BY lastMentionedAtMs DESC, canonicalName COLLATE NOCASE ASC")
    suspend fun getAllCompanies(): List<CompanyEntity>

    @Query("SELECT * FROM companies WHERE companyId = :companyId LIMIT 1")
    suspend fun getCompanyById(companyId: String): CompanyEntity?

    @Query("SELECT * FROM companies WHERE normalizedName = :normalizedName LIMIT 1")
    suspend fun findCompanyByNormalizedName(normalizedName: String): CompanyEntity?

    @Query(
        """
        SELECT * FROM companies
        WHERE canonicalName LIKE '%' || :query || '%'
           OR industry LIKE '%' || :query || '%'
           OR businessModel LIKE '%' || :query || '%'
           OR productsSummary LIKE '%' || :query || '%'
        ORDER BY lastMentionedAtMs DESC
        LIMIT :limit
        """
    )
    suspend fun searchCompanies(query: String, limit: Int = 80): List<CompanyEntity>

    @Query("DELETE FROM companies WHERE companyId = :companyId")
    suspend fun deleteCompany(companyId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRelationship(relationship: RelationshipEntity)

    @Query("SELECT * FROM relationships ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeAllRelationships(limit: Int = 300): Flow<List<RelationshipEntity>>

    @Query("SELECT * FROM relationships ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun getAllRelationships(limit: Int = 300): List<RelationshipEntity>

    @Query(
        """
        SELECT * FROM relationships
        WHERE (fromEntityType = :entityType AND fromEntityId = :entityId)
           OR (toEntityType = :entityType AND toEntityId = :entityId)
        ORDER BY updatedAtMs DESC
        """
    )
    fun observeRelationshipsForEntity(entityType: EntityKind, entityId: String): Flow<List<RelationshipEntity>>

    @Query(
        """
        SELECT * FROM relationships
        WHERE (fromEntityType = :entityType AND fromEntityId = :entityId)
           OR (toEntityType = :entityType AND toEntityId = :entityId)
        ORDER BY updatedAtMs DESC
        """
    )
    suspend fun getRelationshipsForEntity(entityType: EntityKind, entityId: String): List<RelationshipEntity>

    @Query(
        """
        SELECT * FROM relationships
        WHERE fromEntityType = :fromType AND fromEntityId = :fromId
          AND toEntityType = :toType AND toEntityId = :toId
          AND relationshipType = :relType
        LIMIT 1
        """
    )
    suspend fun findExactRelationship(
        fromType: EntityKind,
        fromId: String,
        toType: EntityKind,
        toId: String,
        relType: RelationshipType
    ): RelationshipEntity?

    @Query(
        """
        UPDATE relationships
        SET fromEntityId = :newId, fromEntityName = :newName, updatedAtMs = :updatedAtMs
        WHERE fromEntityType = :entityType AND fromEntityId = :oldId
        """
    )
    suspend fun reassignRelationshipsFrom(
        entityType: EntityKind,
        oldId: String,
        newId: String,
        newName: String,
        updatedAtMs: Long
    )

    @Query(
        """
        UPDATE relationships
        SET toEntityId = :newId, toEntityName = :newName, updatedAtMs = :updatedAtMs
        WHERE toEntityType = :entityType AND toEntityId = :oldId
        """
    )
    suspend fun reassignRelationshipsTo(
        entityType: EntityKind,
        oldId: String,
        newId: String,
        newName: String,
        updatedAtMs: Long
    )

    @Query("DELETE FROM relationships WHERE fromEntityType = toEntityType AND fromEntityId = toEntityId")
    suspend fun deleteSelfRelationships()

    @Query("DELETE FROM relationships WHERE relationshipId = :relationshipId")
    suspend fun deleteRelationship(relationshipId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun upsertAlias(alias: EntityAliasEntity)

    @Query("SELECT * FROM entity_aliases WHERE entityType = :entityType AND normalizedAlias = :normalizedAlias LIMIT 1")
    suspend fun findAlias(entityType: EntityKind, normalizedAlias: String): EntityAliasEntity?

    @Query("SELECT * FROM entity_aliases WHERE entityType = :entityType AND entityId = :entityId ORDER BY createdAtMs ASC")
    suspend fun getAliasesForEntity(entityType: EntityKind, entityId: String): List<EntityAliasEntity>

    @Query("SELECT * FROM entity_aliases WHERE entityType = :entityType AND entityId = :entityId ORDER BY createdAtMs ASC")
    fun observeAliasesForEntity(entityType: EntityKind, entityId: String): Flow<List<EntityAliasEntity>>

    @Query("UPDATE entity_aliases SET entityId = :newId WHERE entityType = :entityType AND entityId = :oldId")
    suspend fun reassignAliases(entityType: EntityKind, oldId: String, newId: String)

    @Query("DELETE FROM entity_aliases WHERE entityType = :entityType AND entityId = :entityId")
    suspend fun deleteAliasesForEntity(entityType: EntityKind, entityId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversationLink(link: ConversationEntityLinkEntity)

    @Query(
        """
        SELECT * FROM conversation_entity_links
        WHERE entityType = :entityType AND entityId = :entityId
        ORDER BY mentionTimestampMs DESC
        LIMIT :limit
        """
    )
    fun observeLinksForEntity(entityType: EntityKind, entityId: String, limit: Int = 80): Flow<List<ConversationEntityLinkEntity>>

    @Query(
        """
        SELECT * FROM conversation_entity_links
        WHERE entityType = :entityType AND entityId = :entityId
        ORDER BY mentionTimestampMs DESC
        LIMIT :limit
        """
    )
    suspend fun getLinksForEntity(entityType: EntityKind, entityId: String, limit: Int = 80): List<ConversationEntityLinkEntity>

    @Query(
        """
        SELECT * FROM conversation_entity_links
        WHERE entityType = :entityType AND entityId = :entityId
          AND sessionId = :sessionId AND ((:transcriptId IS NULL AND transcriptId IS NULL) OR transcriptId = :transcriptId)
        LIMIT 1
        """
    )
    suspend fun findLinkForTranscript(
        entityType: EntityKind,
        entityId: String,
        sessionId: String,
        transcriptId: String?
    ): ConversationEntityLinkEntity?

    @Query("UPDATE conversation_entity_links SET entityId = :newId WHERE entityType = :entityType AND entityId = :oldId")
    suspend fun reassignLinks(entityType: EntityKind, oldId: String, newId: String)

    @Query("DELETE FROM conversation_entity_links WHERE entityType = :entityType AND entityId = :entityId")
    suspend fun deleteLinksForEntity(entityType: EntityKind, entityId: String)

    @Query("UPDATE people SET primaryCompanyId = :newCompanyId, organization = :newCompanyName, updatedAtMs = :updatedAtMs WHERE primaryCompanyId = :oldCompanyId")
    suspend fun reassignPeopleCompany(oldCompanyId: String, newCompanyId: String, newCompanyName: String, updatedAtMs: Long)

    @Query("DELETE FROM conversation_entity_links")
    suspend fun deleteAllLinks()

    @Query("DELETE FROM entity_aliases")
    suspend fun deleteAllAliases()

    @Query("DELETE FROM relationships")
    suspend fun deleteAllRelationships()

    @Query("DELETE FROM companies")
    suspend fun deleteAllCompanies()

    @Query("DELETE FROM people")
    suspend fun deleteAllPeople()

    suspend fun deleteAllGraphData() {
        deleteAllLinks()
        deleteAllAliases()
        deleteAllRelationships()
        deleteAllPeople()
        deleteAllCompanies()
    }
}
