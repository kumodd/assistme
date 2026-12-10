package com.personalai.primary.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationEntityLinkEntity
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.executive.CompanyDraft
import com.personalai.primary.executive.EntityResolutionEngine
import com.personalai.primary.executive.PersonDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExecutiveDirectoryUiState(
    val searchQuery: String = "",
    val people: List<PersonEntity> = emptyList(),
    val companies: List<CompanyEntity> = emptyList(),
    val selectedPerson: PersonEntity? = null,
    val selectedCompany: CompanyEntity? = null,
    val personRelationships: List<RelationshipEntity> = emptyList(),
    val personLinks: List<ConversationEntityLinkEntity> = emptyList(),
    val personCommitments: List<CommitmentEntity> = emptyList(),
    val personQuestions: List<OpenQuestionEntity> = emptyList(),
    val personOpportunities: List<OpportunityEntity> = emptyList(),
    val companyRelationships: List<RelationshipEntity> = emptyList(),
    val companyLinks: List<ConversationEntityLinkEntity> = emptyList(),
    val companyFinancials: List<FinancialRecordEntity> = emptyList(),
    val companyOpportunities: List<OpportunityEntity> = emptyList(),
    val companyRisks: List<RiskEntity> = emptyList(),
    val companyPeople: List<PersonEntity> = emptyList(),
    val isBackfilling: Boolean = false,
    val notice: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExecutiveMemoryViewModel @Inject constructor(
    private val graphDao: ExecutiveGraphDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val entityResolutionEngine: EntityResolutionEngine
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _selectedPersonId = MutableStateFlow<String?>(null)
    private val _selectedCompanyId = MutableStateFlow<String?>(null)
    private val _isBackfilling = MutableStateFlow(false)
    private val _notice = MutableStateFlow<String?>(null)

    private val personDetailFlow = combine(
        _selectedPersonId,
        graphDao.observeAllPeople()
    ) { pid, allPeople ->
        if (pid == null) null else allPeople.firstOrNull { it.personId == pid }
    }.flatMapLatest { person ->
        if (person == null) {
            flowOf(PersonDetailBundle())
        } else {
            combine(
                graphDao.observeRelationshipsForEntity(EntityKind.PERSON, person.personId),
                graphDao.observeLinksForEntity(EntityKind.PERSON, person.personId),
                executiveDao.observeCommitmentsForPersonName(person.canonicalName),
                executiveDao.observeQuestionsForEntityName(person.canonicalName),
                executiveDao.observeOpportunitiesForEntityName(person.canonicalName)
            ) { rels, links, commits, qs, opps ->
                PersonDetailBundle(person, rels, links, commits, qs, opps)
            }
        }
    }

    private val companyDetailFlow = combine(
        _selectedCompanyId,
        graphDao.observeAllCompanies()
    ) { cid, allCompanies ->
        if (cid == null) null else allCompanies.firstOrNull { it.companyId == cid }
    }.flatMapLatest { company ->
        if (company == null) {
            flowOf(CompanyDetailBundle())
        } else {
            combine(
                graphDao.observeRelationshipsForEntity(EntityKind.COMPANY, company.companyId),
                graphDao.observeLinksForEntity(EntityKind.COMPANY, company.companyId),
                executiveDao.observeFinancialsForEntityName(company.canonicalName),
                executiveDao.observeOpportunitiesForEntityName(company.canonicalName),
                executiveDao.observeRisksForEntityName(company.canonicalName),
                graphDao.observeAllPeople()
            ) { vals ->
                @Suppress("UNCHECKED_CAST")
                val rels = vals[0] as List<RelationshipEntity>
                @Suppress("UNCHECKED_CAST")
                val links = vals[1] as List<ConversationEntityLinkEntity>
                @Suppress("UNCHECKED_CAST")
                val fins = vals[2] as List<FinancialRecordEntity>
                @Suppress("UNCHECKED_CAST")
                val opps = vals[3] as List<OpportunityEntity>
                @Suppress("UNCHECKED_CAST")
                val risks = vals[4] as List<RiskEntity>
                @Suppress("UNCHECKED_CAST")
                val allPeople = vals[5] as List<PersonEntity>
                val linkedPeople = allPeople.filter {
                    it.primaryCompanyId == company.companyId ||
                        it.organization.contains(company.canonicalName, ignoreCase = true)
                }
                CompanyDetailBundle(company, rels, links, fins, opps, risks, linkedPeople)
            }
        }
    }

    val uiState: StateFlow<ExecutiveDirectoryUiState> = combine(
        _searchQuery,
        graphDao.observeAllPeople(),
        graphDao.observeAllCompanies(),
        personDetailFlow,
        companyDetailFlow,
        _isBackfilling,
        _notice
    ) { vals ->
        val query = (vals[0] as String).trim()
        @Suppress("UNCHECKED_CAST")
        val allPeople = vals[1] as List<PersonEntity>
        @Suppress("UNCHECKED_CAST")
        val allCompanies = vals[2] as List<CompanyEntity>
        val pDet = vals[3] as PersonDetailBundle
        val cDet = vals[4] as CompanyDetailBundle
        val backfilling = vals[5] as Boolean
        val notice = vals[6] as String?

        val filteredPeople = if (query.isEmpty()) allPeople else allPeople.filter { p ->
            p.canonicalName.contains(query, ignoreCase = true) ||
                p.organization.contains(query, ignoreCase = true) ||
                p.designation.contains(query, ignoreCase = true) ||
                p.relationshipToPrincipal.contains(query, ignoreCase = true)
        }
        val filteredCompanies = if (query.isEmpty()) allCompanies else allCompanies.filter { c ->
            c.canonicalName.contains(query, ignoreCase = true) ||
                c.industry.contains(query, ignoreCase = true) ||
                c.businessModel.contains(query, ignoreCase = true) ||
                c.productsSummary.contains(query, ignoreCase = true)
        }

        ExecutiveDirectoryUiState(
            searchQuery = query,
            people = filteredPeople,
            companies = filteredCompanies,
            selectedPerson = pDet.person,
            selectedCompany = cDet.company,
            personRelationships = pDet.relationships,
            personLinks = pDet.links,
            personCommitments = pDet.commitments,
            personQuestions = pDet.questions,
            personOpportunities = pDet.opportunities,
            companyRelationships = cDet.relationships,
            companyLinks = cDet.links,
            companyFinancials = cDet.financials,
            companyOpportunities = cDet.opportunities,
            companyRisks = cDet.risks,
            companyPeople = cDet.people,
            isBackfilling = backfilling,
            notice = notice
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), ExecutiveDirectoryUiState())

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun selectPerson(personId: String?) {
        _selectedPersonId.value = personId
        if (personId != null) _selectedCompanyId.value = null
    }

    fun selectCompany(companyId: String?) {
        _selectedCompanyId.value = companyId
        if (companyId != null) _selectedPersonId.value = null
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun backfillFromVault() {
        if (_isBackfilling.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBackfilling.value = true
            val count = runCatching { entityResolutionEngine.backfillFromExistingVault() }.getOrDefault(0)
            _notice.value = if (count > 0) {
                "Synced $count entity mention(s) from existing transcripts & voice profiles."
            } else {
                "People & Companies directory is already up to date."
            }
            _isBackfilling.value = false
        }
    }

    fun addManualPerson(
        name: String,
        organization: String,
        designation: String,
        relationship: String,
        contact: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = entityResolutionEngine.resolveOrUpsertPerson(
                PersonDraft(
                    name = name,
                    organization = organization,
                    designation = designation,
                    relationshipToPrincipal = relationship,
                    contactAssociation = contact
                ),
                snippet = "Manually added to Executive Directory"
            )
            _notice.value = if (res != null) "Saved ${res.canonicalName}." else "Enter a valid person name."
        }
    }

    fun updateAndVerifyPerson(
        person: PersonEntity,
        name: String,
        organization: String,
        designation: String,
        relationshipToPrincipal: String,
        contactAssociation: String,
        notes: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanName = name.trim().ifBlank { person.canonicalName }
            val now = System.currentTimeMillis()
            val comp = if (organization.trim().isNotBlank()) {
                entityResolutionEngine.resolveOrUpsertCompany(CompanyDraft(name = organization.trim()), timestampMs = now)
            } else null
            graphDao.upsertPerson(
                person.copy(
                    canonicalName = cleanName,
                    primaryCompanyId = comp?.companyId ?: person.primaryCompanyId,
                    organization = organization.trim(),
                    designation = designation.trim(),
                    relationshipToPrincipal = relationshipToPrincipal.trim(),
                    contactAssociation = contactAssociation.trim(),
                    notes = notes.trim(),
                    verificationStatus = VerificationStatus.USER_VERIFIED,
                    updatedAtMs = now
                )
            )
            _notice.value = "Verified & updated $cleanName."
        }
    }

    fun mergePersonInto(sourceId: String, targetId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            entityResolutionEngine.mergePeople(sourceId, targetId)
                .onSuccess { merged ->
                    _selectedPersonId.value = merged.personId
                    _notice.value = "Merged duplicate into ${merged.canonicalName}."
                }
                .onFailure { err -> _notice.value = "Merge failed: ${err.message}" }
        }
    }

    fun addManualCompany(
        name: String,
        industry: String,
        businessModel: String,
        products: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = entityResolutionEngine.resolveOrUpsertCompany(
                CompanyDraft(
                    name = name,
                    industry = industry,
                    businessModel = businessModel,
                    productsSummary = products
                ),
                snippet = "Manually added to Executive Directory"
            )
            _notice.value = if (res != null) "Saved ${res.canonicalName}." else "Enter a valid company name."
        }
    }

    fun updateAndVerifyCompany(
        company: CompanyEntity,
        name: String,
        industry: String,
        businessModel: String,
        products: String,
        revenue: String,
        valuation: String,
        notes: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanName = name.trim().ifBlank { company.canonicalName }
            graphDao.upsertCompany(
                company.copy(
                    canonicalName = cleanName,
                    industry = industry.trim(),
                    businessModel = businessModel.trim(),
                    productsSummary = products.trim(),
                    revenueSummary = revenue.trim(),
                    valuationSummary = valuation.trim(),
                    notes = notes.trim(),
                    verificationStatus = VerificationStatus.USER_VERIFIED,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            _notice.value = "Verified & updated $cleanName."
        }
    }

    fun mergeCompanyInto(sourceId: String, targetId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            entityResolutionEngine.mergeCompanies(sourceId, targetId)
                .onSuccess { merged ->
                    _selectedCompanyId.value = merged.companyId
                    _notice.value = "Merged duplicate into ${merged.canonicalName}."
                }
                .onFailure { err -> _notice.value = "Merge failed: ${err.message}" }
        }
    }

    private data class PersonDetailBundle(
        val person: PersonEntity? = null,
        val relationships: List<RelationshipEntity> = emptyList(),
        val links: List<ConversationEntityLinkEntity> = emptyList(),
        val commitments: List<CommitmentEntity> = emptyList(),
        val questions: List<OpenQuestionEntity> = emptyList(),
        val opportunities: List<OpportunityEntity> = emptyList()
    )

    private data class CompanyDetailBundle(
        val company: CompanyEntity? = null,
        val relationships: List<RelationshipEntity> = emptyList(),
        val links: List<ConversationEntityLinkEntity> = emptyList(),
        val financials: List<FinancialRecordEntity> = emptyList(),
        val opportunities: List<OpportunityEntity> = emptyList(),
        val risks: List<RiskEntity> = emptyList(),
        val people: List<PersonEntity> = emptyList()
    )
}
