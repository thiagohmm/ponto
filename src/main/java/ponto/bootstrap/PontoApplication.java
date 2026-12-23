package ponto.bootstrap;

import ponto.adapter.out.ai.Assist;
import ponto.adapter.out.ai.Embedder;
import ponto.adapter.out.cache.ReadCache;
import ponto.adapter.out.export.ReportExportAdapter;
import ponto.adapter.out.export.VaultFileAdapter;
import ponto.adapter.out.persistence.AlertSettingsStore;
import ponto.adapter.out.persistence.CompaniesStore;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Diario;
import ponto.adapter.out.persistence.Files;
import ponto.adapter.out.persistence.GraphStore;
import ponto.adapter.out.persistence.HttpClientStore;
import ponto.adapter.out.persistence.MonitorStore;
import ponto.adapter.out.persistence.KanbanStore;
import ponto.adapter.out.persistence.NotesStore;
import ponto.adapter.out.persistence.Repo;
import ponto.adapter.out.persistence.SqlClientStore;
import ponto.adapter.out.persistence.SupportTicketsStore;
import ponto.adapter.out.persistence.VaultStore;
import ponto.adapter.out.storage.Minio;
import ponto.application.port.in.CompanyScope;
import ponto.application.port.in.SearchProvider;
import ponto.application.port.out.AiAssistPort;
import ponto.application.port.out.EmbeddingPort;
import ponto.application.port.out.ObjectStorePort;
import ponto.application.port.out.ReportExporterPort;
import ponto.application.port.out.VaultBackupPort;
import ponto.domain.model.common.Time;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.TimesheetRules;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.DocumentRepository;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hexagonal Composition Root: wires all driven adapters (persistence, storage, AI, cache, export)
 * into CQRS use cases and exposes them through the {@link CompanyScope} inbound port.
 * Construction is delegated to one package-private wiring class per context.
 */
public final class PontoApplication implements CompanyScope {

    private final Db db;
    private final Object lock;
    private final ReadCache cache;
    private final CompaniesStore.Cache companyCache;
    private final Map<Integer, PontoApplication> scopedApps;
    private final LazyAttachments attachments;
    private final AiAssistPort assist;
    private final EmbeddingPort embedder;
    private final ReportExporterPort reportExporter;
    private final VaultBackupPort vaultBackup;
    private final Holidays calendar;

    private volatile String cachedOffRaw;
    private volatile Set<LocalDate> cachedOffSet = Set.of();

    private final TimesheetWiring timesheet;
    private final CompanyWiring company;
    private final NotesWiring notes;
    private final KanbanWiring kanban;
    private final FilesWiring files;
    private final DocumentsWiring documents;
    private final DiarioWiring diario;
    private final VaultWiring vault;
    private final AssistWiring assistW;
    private final ConfigWiring config;
    private final HttpClientWiring httpClient;
    private final SqlClientWiring sqlClient;
    private final TicketsWiring tickets;
    private final SearchWiring search;
    private final AlertsWiring alerts;
    private final GraphWiring graph;
    private final MonitorWiring monitors;
    private final MonitorWiring.Runtime monitorRuntime;

    public PontoApplication(Db db) {
        this(db, Assist.env(), Embedder.env());
    }

    public PontoApplication(Db db, AiAssistPort assist) {
        this(db, assist == null ? Assist.env() : assist, Embedder.env());
    }

    public PontoApplication(Db db, AiAssistPort assist, EmbeddingPort embedder) {
        this(db, new CompaniesStore.Cache(), new ReadCache(), new HashMap<>(),
                new LazyAttachments(db, db.lock),
                assist == null ? Assist.env() : assist,
                embedder == null ? Embedder.env() : embedder,
                new ReportExportAdapter(), new VaultFileAdapter());
    }

    private PontoApplication(Db db, CompaniesStore.Cache companyCache, ReadCache cache,
                             Map<Integer, PontoApplication> scopedApps, LazyAttachments attachments,
                             AiAssistPort assist, EmbeddingPort embedder,
                             ReportExporterPort reportExporter, VaultBackupPort vaultBackup) {
        this(db, companyCache, cache, scopedApps, attachments, assist, embedder, reportExporter, vaultBackup, new MonitorWiring.Runtime()); }
    private PontoApplication(Db db, CompaniesStore.Cache companyCache, ReadCache cache,
                             Map<Integer, PontoApplication> scopedApps, LazyAttachments attachments,
                             AiAssistPort assist, EmbeddingPort embedder,
                             ReportExporterPort reportExporter, VaultBackupPort vaultBackup, MonitorWiring.Runtime monitorRuntime) {
        this.db = db;
        this.lock = db.lock;
        this.companyCache = companyCache;
        this.cache = cache;
        this.scopedApps = scopedApps;
        this.attachments = attachments;
        this.assist = assist;
        this.embedder = embedder;
        this.reportExporter = reportExporter;
        this.vaultBackup = vaultBackup;
        this.monitorRuntime = monitorRuntime;

        // Driven adapters
        CompaniesStore companiesRepo = new CompaniesStore(db, lock, companyCache);
        Repo timesheetRepo = new Repo(db);
        NotesStore notesRepo = new NotesStore(db, lock);
        KanbanStore kanbanRepo = new KanbanStore(db, lock);
        GraphStore graphRepo = new GraphStore(db, lock);
        VaultStore vaultRepo = new VaultStore(db, lock);
        HttpClientStore httpClientRepo = new HttpClientStore(db, lock);
        MonitorStore monitorRepo = new MonitorStore(db);
        SqlClientStore sqlClientRepo = new SqlClientStore(db, lock);
        SupportTicketsStore ticketsRepo = new SupportTicketsStore(db, lock);

        calendar = new Holidays(
                () -> TimesheetRules.offDates(companiesRepo.active().off()),
                () -> extraOffDays(companiesRepo));
        Diario diarioRepo = new Diario(db, lock, timesheetRepo, calendar);

        // Context wirings (order matters: config → timesheet → cross-context consumers)
        config = new ConfigWiring(db, companiesRepo, timesheetRepo, attachments, calendar, cache);
        timesheet = new TimesheetWiring(db, timesheetRepo, cache, calendar,
                companiesRepo::active, config.getConfig()::who);
        company = new CompanyWiring(companiesRepo, cache, id -> {
            synchronized (lock) { scopedApps.remove(id); }
        });
        notes = new NotesWiring(db, notesRepo, attachments, cache, embedder);
        kanban = new KanbanWiring(db, kanbanRepo, attachments, cache);
        files = new FilesWiring(db, attachments, cache);
        documents = new DocumentsWiring(db, attachments);
        diario = new DiarioWiring(db, diarioRepo, cache,
                timesheet.getBankSnapshot()::dailyMinutes,
                timesheet.getDayDetails()::falta, timesheet.getDayDetails()::normal, assist);
        vault = new VaultWiring(vaultRepo);
        assistW = new AssistWiring(assist);
        httpClient = new HttpClientWiring(httpClientRepo);
        sqlClient = new SqlClientWiring(sqlClientRepo);
        tickets = new TicketsWiring(db, ticketsRepo, cache);
        search = new SearchWiring(notes.searchNotes(), tickets.listTickets(), kanban.getKanbanBoard(),
                documents.listDocuments(), timesheet.listEntries());
        alerts = new AlertsWiring(db, attachments, new AlertSettingsStore(db), tickets.listTickets(),
                kanban.getKanbanBoard(), timesheet.getHome(), files.getStorageStatus());
        graph = new GraphWiring(db, graphRepo);
        monitors = new MonitorWiring(monitorRepo, monitorRuntime, db::company);
    }

    private Set<LocalDate> extraOffDays(CompaniesStore companiesRepo) {
        String raw = companiesRepo.active().off();
        if (raw == null) raw = "";
        Set<LocalDate> hit = cachedOffSet;
        if (raw.equals(cachedOffRaw) && hit != null) return hit;
        List<LocalDate> parsed = TimesheetRules.offDates(raw);
        Set<LocalDate> copy = parsed.isEmpty() ? Set.of() : Set.copyOf(parsed);
        cachedOffRaw = raw;
        cachedOffSet = copy;
        return copy;
    }

    /** Test hook: inject a custom ObjectStorePort before first attachment access. */
    public Files filesForTest(ObjectStorePort store) {
        return attachments.override(store);
    }

    @Override
    public PontoApplication forCompany(int id) {
        company.getCompany().byId(id); // throws NotFound for a stale client id; throws before the lock
        PontoApplication hit = scopedApps.get(id);
        if (hit != null) return hit;
        synchronized (lock) {
            hit = scopedApps.get(id);
            if (hit != null) return hit;
            PontoApplication scoped = new PontoApplication(
                    db.forCompany(id), companyCache, cache, scopedApps,
                    attachments, assist, embedder, reportExporter, vaultBackup, monitorRuntime);
            scopedApps.put(id, scoped);
            return scoped;
        }
    }

    @Override public int companyId() { return db.company(); }
    @Override public LocalDate today() { return Time.today(); }
    @Override public void startBackgroundWorkers() { attachments.start(); if (!db.scoped()) monitors.start(new MonitorStore(db)); }
    @Override public void closeResources() { if (!db.scoped()) monitors.stop(); attachments.close(); }

    @Override public ponto.application.port.in.timesheet.RegisterEntryUseCase registerEntry() { return timesheet.registerEntry(); }
    @Override public ponto.application.port.in.timesheet.UpdateEntryUseCase updateEntry() { return timesheet.updateEntry(); }
    @Override public ponto.application.port.in.timesheet.DeleteEntryUseCase deleteEntry() { return timesheet.deleteEntry(); }
    @Override public ponto.application.port.in.timesheet.DeleteDayUseCase deleteDay() { return timesheet.deleteDay(); }
    @Override public ponto.application.port.in.timesheet.SetDayFlagUseCase setDayFlag() { return timesheet.setDayFlag(); }
    @Override public ponto.application.port.in.timesheet.InspectEntryUseCase inspectEntry() { return timesheet.inspectEntry(); }
    @Override public ponto.application.port.in.timesheet.GetHomeQuery getHome() { return timesheet.getHome(); }
    @Override public ponto.application.port.in.timesheet.ListEntriesQuery listEntries() { return timesheet.listEntries(); }
    @Override public ponto.application.port.in.timesheet.GetBankSnapshotQuery getBankSnapshot() { return timesheet.getBankSnapshot(); }
    @Override public ponto.application.port.in.timesheet.GetDayDetailsQuery getDayDetails() { return timesheet.getDayDetails(); }
    @Override public ponto.application.port.in.timesheet.GenerateReportQuery generateReport() { return timesheet.generateReport(); }

    @Override public ponto.application.port.in.company.CreateCompanyUseCase createCompany() { return company.createCompany(); }
    @Override public ponto.application.port.in.company.UpdateCompanyUseCase updateCompany() { return company.updateCompany(); }
    @Override public ponto.application.port.in.company.DeleteCompanyUseCase deleteCompany() { return company.deleteCompany(); }
    @Override public ponto.application.port.in.company.ActivateCompanyUseCase activateCompany() { return company.activateCompany(); }
    @Override public ponto.application.port.in.company.ListCompaniesQuery listCompanies() { return company.listCompanies(); }
    @Override public ponto.application.port.in.company.GetCompanyQuery getCompany() { return company.getCompany(); }

    @Override public ponto.application.port.in.notes.CreateNoteUseCase createNote() { return notes.createNote(); }
    @Override public ponto.application.port.in.notes.UpdateNoteUseCase updateNote() { return notes.updateNote(); }
    @Override public ponto.application.port.in.notes.MoveNoteUseCase moveNote() { return notes.moveNote(); }
    @Override public ponto.application.port.in.notes.DeleteNoteUseCase deleteNote() { return notes.deleteNote(); }
    @Override public ponto.application.port.in.notes.ManageNoteTagsUseCase manageNoteTags() { return notes.manageNoteTags(); }
    @Override public ponto.application.port.in.notes.ManageTagsUseCase manageTags() { return notes.manageTags(); }
    @Override public ponto.application.port.in.notes.ManageFoldersUseCase manageFolders() { return notes.manageFolders(); }
    @Override public ponto.application.port.in.notes.RestoreNoteRevisionUseCase restoreNoteRevision() { return notes.restoreNoteRevision(); }
    @Override public ponto.application.port.in.notes.ManageNoteTemplatesUseCase manageNoteTemplates() { return notes.manageNoteTemplates(); }
    @Override public ponto.application.port.in.notes.GetNoteQuery getNote() { return notes.getNote(); }
    @Override public ponto.application.port.in.notes.ListNotesQuery listNotes() { return notes.listNotes(); }
    @Override public ponto.application.port.in.notes.SearchNotesQuery searchNotes() { return notes.searchNotes(); }
    @Override public ponto.application.port.in.notes.ListNoteRevisionsQuery listNoteRevisions() { return notes.listNoteRevisions(); }
    @Override public ponto.application.port.in.notes.GetNoteLinksQuery getNoteLinks() { return notes.getNoteLinks(); }
    @Override public ponto.application.port.in.notes.ListTagsQuery listTags() { return notes.listTags(); }
    @Override public ponto.application.port.in.notes.ListFoldersQuery listFolders() { return notes.listFolders(); }
    @Override public ponto.application.port.in.notes.ListNoteTemplatesQuery listNoteTemplates() { return notes.listNoteTemplates(); }

    @Override public ponto.application.port.in.kanban.ManageKanbanColumnUseCase manageKanbanColumn() { return kanban.manageKanbanColumn(); }
    @Override public ponto.application.port.in.kanban.CreateKanbanCardUseCase createKanbanCard() { return kanban.createKanbanCard(); }
    @Override public ponto.application.port.in.kanban.UpdateKanbanCardUseCase updateKanbanCard() { return kanban.updateKanbanCard(); }
    @Override public ponto.application.port.in.kanban.MoveKanbanCardUseCase moveKanbanCard() { return kanban.moveKanbanCard(); }
    @Override public ponto.application.port.in.kanban.BlockKanbanCardUseCase blockKanbanCard() { return kanban.blockKanbanCard(); }
    @Override public ponto.application.port.in.kanban.DeleteKanbanCardUseCase deleteKanbanCard() { return kanban.deleteKanbanCard(); }
    @Override public ponto.application.port.in.kanban.GetKanbanBoardQuery getKanbanBoard() { return kanban.getKanbanBoard(); }

    @Override public ponto.application.port.in.files.UploadAttachmentUseCase uploadAttachment() { return files.uploadAttachment(); }
    @Override public ponto.application.port.in.files.DeleteAttachmentUseCase deleteAttachment() { return files.deleteAttachment(); }
    @Override public ponto.application.port.in.files.RetryStorageJobsUseCase retryStorageJobs() { return files.retryStorageJobs(); }
    @Override public ponto.application.port.in.files.ListAttachmentsQuery listAttachments() { return files.listAttachments(); }
    @Override public ponto.application.port.in.files.DownloadAttachmentQuery downloadAttachment() { return files.downloadAttachment(); }
    @Override public ponto.application.port.in.files.GetStorageStatusQuery getStorageStatus() { return files.getStorageStatus(); }

    @Override public ponto.application.port.in.documents.ListDocumentsQuery listDocuments() { return documents.listDocuments(); }
    @Override public ponto.application.port.in.documents.ManageDocumentsUseCase manageDocuments() { return documents.manageDocuments(); }
    @Override public ponto.application.port.in.documents.DownloadDocumentQuery downloadDocument() { return documents.downloadDocument(); }
    @Override public ponto.application.port.in.documents.ManageDocTagsUseCase manageDocTags() { return documents.manageDocTags(); }

    @Override public ponto.application.port.in.diario.GetDailySnapshotQuery getDailySnapshot() { return diario.getDailySnapshot(); }
    @Override public ponto.application.port.in.diario.GenerateDailyDigestUseCase generateDailyDigest() { return diario.generateDailyDigest(); }

    @Override public ponto.application.port.in.vault.SealVaultUseCase sealVault() { return vault.sealVault(); }
    @Override public ponto.application.port.in.vault.CreateVaultItemUseCase createVaultItem() { return vault.createVaultItem(); }
    @Override public ponto.application.port.in.vault.ImportVaultItemsUseCase importVaultItems() { return vault.importVaultItems(); }
    @Override public ponto.application.port.in.vault.UpdateVaultItemUseCase updateVaultItem() { return vault.updateVaultItem(); }
    @Override public ponto.application.port.in.vault.DeleteVaultItemUseCase deleteVaultItem() { return vault.deleteVaultItem(); }
    @Override public ponto.application.port.in.vault.WipeCompanyVaultUseCase wipeCompanyVault() { return vault.wipeCompanyVault(); }
    @Override public ponto.application.port.in.vault.RekeyVaultUseCase rekeyVault() { return vault.rekeyVault(); }
    @Override public ponto.application.port.in.vault.GetVaultMetaQuery getVaultMeta() { return vault.getVaultMeta(); }
    @Override public ponto.application.port.in.vault.ListVaultItemsQuery listVaultItems() { return vault.listVaultItems(); }
    @Override public ponto.application.port.in.vault.GetVaultItemQuery getVaultItem() { return vault.getVaultItem(); }

    @Override public ponto.application.port.in.assist.GetAssistStatusQuery getAssistStatus() { return assistW.getAssistStatus(); }
    @Override public ponto.application.port.in.assist.SuggestNoteTagsQuery suggestNoteTags() { return assistW.suggestNoteTags(); }
    @Override public ponto.application.port.in.assist.SuggestJustificationQuery suggestJustification() { return assistW.suggestJustification(); }

    @Override public ponto.application.port.in.config.GetConfigQuery getConfig() { return config.getConfig(); }
    @Override public ponto.application.port.in.config.UpdateConfigUseCase updateConfig() { return config.updateConfig(); }
    @Override public ponto.application.port.in.config.GetHealthQuery getHealth() { return config.getHealth(); }

    @Override public ponto.application.port.in.httpclient.GetHttpClientCollectionQuery getHttpClientCollection() { return httpClient.getHttpClientCollection(); }
    @Override public ponto.application.port.in.httpclient.SaveHttpClientCollectionUseCase saveHttpClientCollection() { return httpClient.saveHttpClientCollection(); }

    @Override public ponto.application.port.in.sqlclient.GetSqlClientConnectionsQuery getSqlClientConnections() { return sqlClient.getSqlClientConnections(); }
    @Override public ponto.application.port.in.sqlclient.SaveSqlClientConnectionsUseCase saveSqlClientConnections() { return sqlClient.saveSqlClientConnections(); }

    @Override public ponto.application.port.in.tickets.ListTicketsQuery listTickets() { return tickets.listTickets(); }
    @Override public ponto.application.port.in.alerts.ListAlertsQuery listAlerts() { return alerts.listAlerts(); }
    @Override public ponto.application.port.in.alerts.UpdateAlertSettingsUseCase updateAlertSettings() { return alerts.updateAlertSettings(); }
    @Override public ponto.application.port.in.graph.GetGraphQuery getGraph() { return graph.getGraph(); }
    @Override public ponto.application.port.in.monitor.ListMonitorsQuery listMonitors() { return monitors.listMonitors(); }
    @Override public ponto.application.port.in.monitor.SaveMonitorUseCase saveMonitor() { return monitors.saveMonitor(); }
    @Override public ponto.application.port.in.monitor.DeleteMonitorUseCase deleteMonitor() { return monitors.deleteMonitor(); }
    @Override public ponto.application.port.in.monitor.SetMonitorPausedUseCase setMonitorPaused() { return monitors.setMonitorPaused(); }
    @Override public ponto.application.port.in.monitor.RunMonitorUseCase runMonitor() { return monitors.runMonitor(); }
    @Override public ponto.application.port.in.monitor.MonitorHistoryQuery monitorHistory() { return monitors.monitorHistory(); }
    @Override public ponto.application.port.in.monitor.MonitorHistoryBatchQuery monitorHistoryBatch() { return monitors.monitorHistoryBatch(); }
    @Override public ponto.application.port.in.SearchProvider search() { return search.search(); }
    @Override public ponto.application.port.in.tickets.CreateTicketUseCase createTicket() { return tickets.createTicket(); }
    @Override public ponto.application.port.in.tickets.UpdateTicketUseCase updateTicket() { return tickets.updateTicket(); }
    @Override public ponto.application.port.in.tickets.DeleteTicketUseCase deleteTicket() { return tickets.deleteTicket(); }

    @Override public ReportExporterPort reportExporter() { return reportExporter; }
    @Override public VaultBackupPort vaultBackup() { return vaultBackup; }

    /**
     * Lazy shared AttachmentRepository holder so all company scopes share one worker thread
     * and tests can inject a fake ObjectStorePort before first use.
     */
    private static final class LazyAttachments implements AttachmentRepository, DocumentRepository {
        private final Db db;
        private final Object lock;
        private ObjectStorePort store;
        private Files delegate;

        LazyAttachments(Db db, Object lock) {
            this.db = db;
            this.lock = lock;
        }

        private Files raw() {
            synchronized (lock) {
                if (store == null) store = Minio.env();
                if (delegate == null) delegate = new Files(db, lock, store);
                return delegate;
            }
        }

        Files override(ObjectStorePort custom) {
            synchronized (lock) {
                this.store = custom;
                this.delegate = new Files(db, lock, custom);
                return delegate;
            }
        }

        @Override public void start() { raw().start(); }
        @Override public void close() { synchronized (lock) { if (delegate != null) delegate.close(); } }
        @Override public void retry() { raw().retry(); }
        @Override public boolean configured() { return raw().configured(); }
        @Override public boolean storageUp() { return raw().storageUp(); }
        @Override public int pending() { return raw().pending(); }
        @Override public long maxUploadBytes() { return Files.maxUpload(); }
        @Override public long maxDocUploadBytes() { return Files.maxDocUpload(); }
        @Override public List<ponto.domain.model.alerts.SyncFailure> syncFailures(int companyId) { return raw().syncFailures(companyId); }

        @Override public Map<Integer, List<String>> namesByNotes(int companyId, Collection<Integer> noteIds) { return raw().namesByNotes(companyId, noteIds); }
        @Override public List<NoteFile> listNoteFiles(int companyId, int noteId) { return raw().listNoteFiles(companyId, noteId); }
        @Override public Map<Integer, String> statesForNote(int companyId, int noteId) { return raw().statesForNote(companyId, noteId); }
        @Override public NoteFile addNoteFile(int companyId, int noteId, String name, String contentType, byte[] data) { return raw().addNoteFile(companyId, noteId, name, contentType, data); }
        @Override public NoteFile mustNoteFile(int companyId, int id) { return raw().mustNoteFile(companyId, id); }
        @Override public byte[] downloadNoteFile(int companyId, int id) { return raw().downloadNoteFile(companyId, id); }
        @Override public void removeNoteFile(int companyId, int id) { raw().removeNoteFile(companyId, id); }
        @Override public String noteFileState(int companyId, int id) { return raw().noteFileState(companyId, id); }

        @Override public List<KanbanCardFile> listCardFiles(int companyId, int cardId) { return raw().listCardFiles(companyId, cardId); }
        @Override public Map<Integer, String> statesForCard(int companyId, int cardId) { return raw().statesForCard(companyId, cardId); }
        @Override public KanbanCardFile addCardFile(int companyId, int cardId, String name, String contentType, byte[] data) { return raw().addCardFile(companyId, cardId, name, contentType, data); }
        @Override public KanbanCardFile mustCardFile(int companyId, int id) { return raw().mustCardFile(companyId, id); }
        @Override public byte[] downloadCardFile(int companyId, int id) { return raw().downloadCardFile(companyId, id); }
        @Override public void removeCardFile(int companyId, int id) { raw().removeCardFile(companyId, id); }
        @Override public String cardFileState(int companyId, int id) { return raw().cardFileState(companyId, id); }

        @Override public void scheduleNoteDeletion(int companyId, int noteId) { raw().scheduleNoteDeletion(companyId, noteId); }
        @Override public void scheduleCardDeletion(int companyId, int cardId) { raw().scheduleCardDeletion(companyId, cardId); }
        @Override public void kick() { raw().kick(); }

        @Override public List<DocFile> listDocs(int companyId, String q, Integer tagId) { return raw().listDocs(companyId, q, tagId); }
        @Override public DocFile addDoc(int companyId, String name, String contentType, byte[] data) { return raw().addDoc(companyId, name, contentType, data); }
        @Override public DocFile mustDoc(int companyId, int id) { return raw().mustDoc(companyId, id); }
        @Override public byte[] downloadDoc(int companyId, int id) { return raw().downloadDoc(companyId, id); }
        @Override public DocFile renameDoc(int companyId, int id, String name) { return raw().renameDoc(companyId, id, name); }
        @Override public void removeDoc(int companyId, int id) { raw().removeDoc(companyId, id); }
        @Override public String docState(int companyId, int id) { return raw().docState(companyId, id); }
        @Override public Map<Integer, String> docStates(int companyId, Collection<Integer> docIds) { return raw().docStates(companyId, docIds); }

        @Override public List<DocTag> listDocTags(int companyId) { return raw().listDocTags(companyId); }
        @Override public DocTag addDocTag(int companyId, String name, String color) { return raw().addDocTag(companyId, name, color); }
        @Override public DocTag updateDocTag(int companyId, int id, String name, String color) { return raw().updateDocTag(companyId, id, name, color); }
        @Override public void removeDocTag(int companyId, int id) { raw().removeDocTag(companyId, id); }
        @Override public Map<Integer, List<DocTag>> docTags(int companyId, Collection<Integer> docIds) { return raw().docTags(companyId, docIds); }
        @Override public DocFile setDocTags(int companyId, int docId, List<Integer> tagIds) { return raw().setDocTags(companyId, docId, tagIds); }
    }
}
