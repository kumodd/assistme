package com.personalai.primary.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.ai.contracts.LlmEngine
import com.personalai.primary.ai.contracts.LlmThinkingConfig
import com.personalai.primary.ai.runtime.DeviceTierManager
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.executive.DailyExecutiveBriefingEngine
import com.personalai.primary.executive.DailyExecutiveBriefingReport
import com.personalai.primary.executive.ExecutiveExtractionEngine
import com.personalai.primary.memory.GroundedSourceSnippet
import com.personalai.primary.memory.LlmProviderType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DailyBriefingUiState(
    val report: DailyExecutiveBriefingReport = DailyExecutiveBriefingEngine.generateReport(System.currentTimeMillis()),
    val transcriptCount: Int = 0,
    val aiSynthesis: String? = null,
    val isPolishingWithAi: Boolean = false,
    val isBackfilling: Boolean = false,
    val notice: String? = null
)

@HiltViewModel
class DailyBriefingViewModel @Inject constructor(
    private val executiveDao: ExecutiveIntelligenceDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val transcriptDao: TranscriptDao,
    private val extractionEngine: ExecutiveExtractionEngine,
    private val settingsRepo: PrimarySettingsRepository,
    private val deviceTierManager: DeviceTierManager,
    private val llmEngine: LlmEngine
) : ViewModel() {

    private val _aiSynthesis = MutableStateFlow<String?>(null)
    private val _isPolishing = MutableStateFlow(false)
    private val _isBackfilling = MutableStateFlow(false)
    private val _notice = MutableStateFlow<String?>(null)

    @Suppress("UNCHECKED_CAST")
    val uiState: StateFlow<DailyBriefingUiState> = combine(
        listOf(
            executiveDao.observeCommitments(300),
            executiveDao.observeDecisions(300),
            executiveDao.observeOpportunities(300),
            executiveDao.observeRisks(300),
            executiveDao.observeFinancialRecords(300),
            executiveDao.observeAllOpenQuestions(200),
            executiveGraphDao.observeAllPeople(),
            executiveGraphDao.observeAllCompanies(),
            executiveGraphDao.observeAllRelationships(300),
            executiveDao.observeRecentConversations(120),
            executiveDao.observeRecentEvidence(400),
            transcriptDao.observeRecentTranscripts(200),
            _aiSynthesis,
            _isPolishing,
            _isBackfilling,
            _notice
        )
    ) { vals ->
        val transcripts = vals[11] as List<*>
        val report = DailyExecutiveBriefingEngine.generateReport(
            nowMs = System.currentTimeMillis(),
            commitments = vals[0] as List<CommitmentEntity>,
            decisions = vals[1] as List<DecisionEntity>,
            opportunities = vals[2] as List<OpportunityEntity>,
            risks = vals[3] as List<RiskEntity>,
            financials = vals[4] as List<FinancialRecordEntity>,
            openQuestions = vals[5] as List<OpenQuestionEntity>,
            people = vals[6] as List<PersonEntity>,
            companies = vals[7] as List<CompanyEntity>,
            relationships = vals[8] as List<RelationshipEntity>,
            sessions = vals[9] as List<ConversationSessionEntity>,
            evidenceReferences = vals[10] as List<EvidenceReferenceEntity>
        )
        DailyBriefingUiState(
            report = report,
            transcriptCount = transcripts.size,
            aiSynthesis = vals[12] as String?,
            isPolishingWithAi = vals[13] as Boolean,
            isBackfilling = vals[14] as Boolean,
            notice = vals[15] as String?
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), DailyBriefingUiState())

    fun clearNotice() {
        _notice.value = null
    }

    fun backfillPastTranscripts() {
        if (_isBackfilling.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBackfilling.value = true
            try {
                val transcripts = transcriptDao.getRecentTranscripts(200)
                var processed = 0
                for (tr in transcripts) {
                    if (tr.text.isBlank() || tr.text.startsWith("[Inaudible")) continue
                    if (extractionEngine.extractAndPersist(tr, useLiteRt = false).isSuccess) {
                        processed++
                    }
                }
                _notice.value = if (processed > 0) {
                    "Extracted structured intelligence across $processed transcript(s)."
                } else {
                    "No transcripts available to scan yet."
                }
            } catch (t: Throwable) {
                _notice.value = "Backfill error: ${t.message}"
            } finally {
                _isBackfilling.value = false
            }
        }
    }

    fun synthesizeExecutiveNarrative() {
        val currentReport = uiState.value.report
        if (!currentReport.hasAnyEvidence) {
            _notice.value = "Capture speech or run historical backfill before AI synthesis."
            return
        }
        if (_isPolishing.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isPolishing.value = true
            try {
                val settings = settingsRepo.getSettings()
                if (settings.llmProviderType != LlmProviderType.LOCAL_LITERT_LM) {
                    _aiSynthesis.value = currentReport.markdownBody
                    _notice.value = "Generated offline structured narrative."
                    return@launch
                }
                if (deviceTierManager.ensureLlmReady(isNightDeepBrief = false).isFailure) {
                    _aiSynthesis.value = currentReport.markdownBody
                    _notice.value = "Local LLM unavailable; showing evidence-grounded markdown brief."
                    return@launch
                }
                val snippets = listOf(
                    GroundedSourceSnippet(
                        citationTag = "S1",
                        transcriptId = "daily_briefing",
                        timestampMs = currentReport.generatedAtMs,
                        formattedTime = currentReport.dateLabel,
                        text = currentReport.markdownBody.take(4_000)
                    )
                )
                val res = llmEngine.generateProductivityBrief(
                    statsContext = "Strict rule: synthesize ONLY the items below. Never invent urgency, deadlines, or confirmed deals.",
                    sources = snippets,
                    thinkingConfig = LlmThinkingConfig(
                        enableThinking = settings.eodThinkingBudget > 0,
                        thinkingTokenBudget = settings.eodThinkingBudget.coerceAtMost(512)
                    )
                )
                deviceTierManager.onUserInteractionFinished()
                res.onSuccess { text ->
                    _aiSynthesis.value = text
                    _notice.value = "Generated local AI executive synthesis."
                }.onFailure { err ->
                    _aiSynthesis.value = currentReport.markdownBody
                    _notice.value = "Using structured brief (AI fallback: ${err.message})."
                }
            } finally {
                _isPolishing.value = false
            }
        }
    }
}
