package ponto.bootstrap;

import ponto.adapter.out.ai.Assist;
import ponto.adapter.out.ai.Embedder;
import ponto.adapter.out.cache.ReadCache;
import ponto.adapter.out.export.ReportExportAdapter;
import ponto.adapter.out.export.VaultFileAdapter;
import ponto.adapter.out.persistence.*;
import ponto.adapter.out.storage.Minio;
import ponto.application.port.in.CompanyScope;
import ponto.application.port.in.SearchProvider;
import ponto.application.port.in.assist.*;
import ponto.application.port.in.company.*;
import ponto.application.port.in.config.*;
import ponto.application.port.in.diario.*;
import ponto.application.port.in.documents.*;
import ponto.application.port.in.files.*;
import ponto.application.port.in.httpclient.*;
import ponto.application.port.in.sqlclient.*;
import ponto.application.port.in.kanban.*;
import ponto.application.port.in.notes.*;
import ponto.application.port.in.tickets.*;
import ponto.application.port.in.timesheet.*;
import ponto.application.port.in.vault.*;
import ponto.application.port.out.*;
import ponto.application.usecase.assist.*;
import ponto.application.usecase.company.*;
import ponto.application.usecase.config.*;
import ponto.application.usecase.diario.*;
import ponto.application.usecase.documents.*;
import ponto.application.usecase.files.*;
import ponto.application.usecase.httpclient.*;
import ponto.application.usecase.sqlclient.*;
import ponto.application.usecase.kanban.*;
import ponto.application.usecase.notes.*;
import ponto.application.usecase.tickets.*;
import ponto.application.usecase.GlobalSearchInteractor;
import ponto.application.usecase.timesheet.*;
import ponto.application.usecase.vault.*;
import ponto.domain.model.*;

import java.time.LocalDate;
import java.util.*;

/**
 * Hexagonal Composition Root: wires all driven adapters (persistence, storage, AI, cache, export)
 * into CQRS use cases and exposes them through the {@link CompanyScope} inbound port.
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

    private volatile String cachedOffRaw;
    private volatile Set<LocalDate> cachedOffSet = Set.of();

    // Inbound ports (CQRS Use Cases & Queries)
    private final RegisterEntryUseCase registerEntry;
    private final UpdateEntryUseCase updateEntry;
    private final DeleteEntryUseCase deleteEntry;
    private final DeleteDayUseCase deleteDay;
    private final SetDayFlagUseCase setDayFlag;
    private final InspectEntryUseCase inspectEntry;
    private final GetHomeQuery getHome;
    private final ListEntriesQuery listEntries;
    private final GetBankSnapshotQuery getBankSnapshot;
    private final GetDayDetailsQuery getDayDetails;
    private final GenerateReportQuery generateReport;

    private final CreateCompanyUseCase createCompany;
    private final UpdateCompanyUseCase updateCompany;
    private final DeleteCompanyUseCase deleteCompany;
    private final ActivateCompanyUseCase activateCompany;
    private final ListCompaniesQuery listCompanies;
    private final GetCompanyQuery getCompany;

    private final CreateNoteUseCase createNote;
    private final UpdateNoteUseCase updateNote;
    private final MoveNoteUseCase moveNote;
    private final DeleteNoteUseCase deleteNote;
    private final ManageNoteTagsUseCase manageNoteTags;
    private final ManageTagsUseCase manageTags;
    private final ManageFoldersUseCase manageFolders;
    private final RestoreNoteRevisionUseCase restoreNoteRevision;
    private final ManageNoteTemplatesUseCase manageNoteTemplates;
    private final GetNoteQuery getNote;
    private final ListNotesQuery listNotes;
    private final SearchNotesQuery searchNotes;
    private final ListNoteRevisionsQuery listNoteRevisions;
    private final GetNoteLinksQuery getNoteLinks;
    private final ListTagsQuery listTags;
    private final ListFoldersQuery listFolders;
    private final ListNoteTemplatesQuery listNoteTemplates;

    private final ManageKanbanColumnUseCase manageKanbanColumn;
    private final CreateKanbanCardUseCase createKanbanCard;
    private final UpdateKanbanCardUseCase updateKanbanCard;
    private final MoveKanbanCardUseCase moveKanbanCard;
    private final BlockKanbanCardUseCase blockKanbanCard;
    private final DeleteKanbanCardUseCase deleteKanbanCard;
    private final GetKanbanBoardQuery getKanbanBoard;

    private final UploadAttachmentUseCase uploadAttachment;
    private final DeleteAttachmentUseCase deleteAttachment;
    private final RetryStorageJobsUseCase retryStorageJobs;
    private final ListAttachmentsQuery listAttachments;
    private final DownloadAttachmentQuery downloadAttachment;
    private final GetStorageStatusQuery getStorageStatus;

    private final ListDocumentsQuery listDocuments;
    private final ManageDocumentsUseCase manageDocuments;
    private final DownloadDocumentQuery downloadDocument;
    private final ManageDocTagsUseCase manageDocTags;

    private final GetDailySnapshotQuery getDailySnapshot;
    private final GenerateDailyDigestUseCase generateDailyDigest;

    private final SealVaultUseCase sealVault;
    private final CreateVaultItemUseCase createVaultItem;
    private final ImportVaultItemsUseCase importVaultItems;
    private final UpdateVaultItemUseCase updateVaultItem;
    private final DeleteVaultItemUseCase deleteVaultItem;
    private final WipeCompanyVaultUseCase wipeCompanyVault;
    private final RekeyVaultUseCase rekeyVault;
    private final GetVaultMetaQuery getVaultMeta;
    private final ListVaultItemsQuery listVaultItems;
    private final GetVaultItemQuery getVaultItem;

    private final GetAssistStatusQuery getAssistStatus;
    private final SuggestNoteTagsQuery suggestNoteTags;
    private final SuggestJustificationQuery suggestJustification;

    private final GetConfigQuery getConfig;
    private final UpdateConfigUseCase updateConfig;
    private final GetHealthQuery getHealth;

    private final GetHttpClientCollectionQuery getHttpClientCollection;
    private final SaveHttpClientCollectionUseCase saveHttpClientCollection;

    private final GetSqlClientConnectionsQuery getSqlClientConnections;
    private final SaveSqlClientConnectionsUseCase saveSqlClientConnections;

    private final ListTicketsQuery listTickets;
    private final CreateTicketUseCase createTicket;
    private final UpdateTicketUseCase updateTicket;
    private final DeleteTicketUseCase deleteTicket;

    private final SearchProvider search;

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

        // Driven adapters
        CompaniesStore companiesRepo = new CompaniesStore(db, lock, companyCache);
        Repo timesheetRepo = new Repo(db);
        NotesStore notesRepo = new NotesStore(db, lock);
        KanbanStore kanbanRepo = new KanbanStore(db, lock);
        VaultStore vaultRepo = new VaultStore(db, lock);
        HttpClientStore httpClientRepo = new HttpClientStore(db, lock);
        SqlClientStore sqlClientRepo = new SqlClientStore(db, lock);
        SupportTicketsStore ticketsRepo = new SupportTicketsStore(db, lock);

        Holidays calendar = new Holidays(
                () -> TimesheetRules.offDates(companiesRepo.active().off()),
                () -> extraOffDays(companiesRepo));
        Diario diarioRepo = new Diario(db, lock, timesheetRepo, calendar);

        // Company use cases
        this.createCompany = new CreateCompanyInteractor(companiesRepo, cache);
        this.updateCompany = new UpdateCompanyInteractor(companiesRepo, cache);
        this.deleteCompany = new DeleteCompanyInteractor(companiesRepo, cache, id -> {
            synchronized (lock) { scopedApps.remove(id); }
        });
        this.activateCompany = new ActivateCompanyInteractor(companiesRepo, cache);
        this.listCompanies = new ListCompaniesInteractor(companiesRepo);
        this.getCompany = new GetCompanyInteractor(companiesRepo);

        // Config & Health use cases
        this.getConfig = new GetConfigInteractor(db, db, db, companiesRepo, timesheetRepo, attachments, calendar);
        this.updateConfig = new UpdateConfigInteractor(db, db, db, companiesRepo, cache, getConfig);
        this.getHealth = new GetHealthInteractor(db);

        // Timesheet use cases
        this.registerEntry = new RegisterEntryInteractor(db, timesheetRepo, cache, db::company);
        this.updateEntry = new UpdateEntryInteractor(db, timesheetRepo, cache, db::company);
        this.deleteEntry = new DeleteEntryInteractor(db, timesheetRepo, cache, db::company);
        this.deleteDay = new DeleteDayInteractor(db, timesheetRepo, cache, db::company);
        this.setDayFlag = new SetDayFlagInteractor(db, timesheetRepo, cache, db::company);
        this.inspectEntry = new InspectEntryInteractor(db, timesheetRepo);
        this.getHome = new GetHomeInteractor(db, timesheetRepo, db, cache, calendar, companiesRepo::active, getConfig::who);
        this.listEntries = new ListEntriesInteractor(db, timesheetRepo, cache, db::company, calendar, companiesRepo::active);
        this.getBankSnapshot = new GetBankSnapshotInteractor(db, timesheetRepo, cache, db::company, calendar, companiesRepo::active);
        this.getDayDetails = new GetDayDetailsInteractor(db, timesheetRepo, calendar, companiesRepo::active);
        this.generateReport = new GenerateReportInteractor(db, timesheetRepo, db, calendar, getBankSnapshot, companiesRepo::active, getConfig::who);

        // Notes use cases
        this.createNote = new CreateNoteInteractor(notesRepo, cache, db::company);
        this.updateNote = new UpdateNoteInteractor(notesRepo, cache, db::company);
        this.moveNote = new MoveNoteInteractor(notesRepo, cache, db::company);
        this.deleteNote = new DeleteNoteInteractor(db, notesRepo, attachments, cache, db::company);
        this.manageNoteTags = new ManageNoteTagsInteractor(notesRepo, cache, db::company);
        this.manageTags = new ManageTagsInteractor(notesRepo, cache, db::company);
        this.manageFolders = new ManageFoldersInteractor(db, notesRepo, cache, db::company);
        this.restoreNoteRevision = new RestoreNoteRevisionInteractor(notesRepo, cache, db::company);
        this.manageNoteTemplates = new ManageNoteTemplatesInteractor(notesRepo, cache, db::company);
        this.getNote = new GetNoteInteractor(notesRepo);
        this.listNotes = new ListNotesInteractor(notesRepo, cache, db::company);
        this.searchNotes = new SearchNotesInteractor(notesRepo, embedder);
        this.listNoteRevisions = new ListNoteRevisionsInteractor(notesRepo);
        this.getNoteLinks = new GetNoteLinksInteractor(notesRepo);
        this.listTags = new ListTagsInteractor(notesRepo, cache, db::company);
        this.listFolders = new ListFoldersInteractor(notesRepo, cache, db::company);
        this.listNoteTemplates = new ListNoteTemplatesInteractor(notesRepo, cache, db::company);

        // Kanban use cases
        this.manageKanbanColumn = new ManageKanbanColumnInteractor(db, kanbanRepo, attachments, cache, db::company);
        this.createKanbanCard = new CreateKanbanCardInteractor(kanbanRepo, cache, db::company);
        this.updateKanbanCard = new UpdateKanbanCardInteractor(kanbanRepo, cache, db::company);
        this.moveKanbanCard = new MoveKanbanCardInteractor(kanbanRepo, cache, db::company);
        this.blockKanbanCard = new BlockKanbanCardInteractor(kanbanRepo, cache, db::company);
        this.deleteKanbanCard = new DeleteKanbanCardInteractor(db, kanbanRepo, attachments, cache, db::company);
        this.getKanbanBoard = new GetKanbanBoardInteractor(kanbanRepo, cache, db::company);

        // Files / Attachments use cases
        this.uploadAttachment = new UploadAttachmentInteractor(attachments, cache, db::company);
        this.deleteAttachment = new DeleteAttachmentInteractor(attachments, cache, db::company);
        this.retryStorageJobs = new RetryStorageJobsInteractor(attachments);
        this.listAttachments = new ListAttachmentsInteractor(attachments, db::company);
        this.downloadAttachment = new DownloadAttachmentInteractor(attachments, db::company);
        this.getStorageStatus = new GetStorageStatusInteractor(attachments);

        // Documents use cases
        this.listDocuments = new ListDocumentsInteractor(attachments, db::company);
        this.manageDocuments = new ManageDocumentsInteractor(attachments, db::company);
        this.downloadDocument = new DownloadDocumentInteractor(attachments, db::company);
        this.manageDocTags = new ManageDocTagsInteractor(attachments, db::company);

        // Diario use cases
        this.getDailySnapshot = new GetDailySnapshotInteractor(diarioRepo, cache, db::company,
                getBankSnapshot::dailyMinutes, getDayDetails::falta, getDayDetails::normal);
        this.generateDailyDigest = new GenerateDailyDigestInteractor(diarioRepo, assist, cache, db::company,
                getBankSnapshot::dailyMinutes, getDayDetails::falta, getDayDetails::normal);

        // Vault use cases
        this.sealVault = new SealVaultInteractor(vaultRepo);
        this.createVaultItem = new CreateVaultItemInteractor(vaultRepo);
        this.importVaultItems = new ImportVaultItemsInteractor(vaultRepo);
        this.updateVaultItem = new UpdateVaultItemInteractor(vaultRepo);
        this.deleteVaultItem = new DeleteVaultItemInteractor(vaultRepo);
        this.wipeCompanyVault = new WipeCompanyVaultInteractor(vaultRepo);
        this.rekeyVault = new RekeyVaultInteractor(vaultRepo);
        this.getVaultMeta = new GetVaultMetaInteractor(vaultRepo);
        this.listVaultItems = new ListVaultItemsInteractor(vaultRepo);
        this.getVaultItem = new GetVaultItemInteractor(vaultRepo);

        // Assist use cases
        this.getAssistStatus = new GetAssistStatusInteractor(assist);
        this.suggestNoteTags = new SuggestNoteTagsInteractor(assist);
        this.suggestJustification = new SuggestJustificationInteractor(assist);

        // HttpClient Collection use cases
        this.getHttpClientCollection = new GetHttpClientCollectionInteractor(httpClientRepo);
        this.saveHttpClientCollection = new SaveHttpClientCollectionInteractor(httpClientRepo);

        // SqlClient Connections use cases
        this.getSqlClientConnections = new GetSqlClientConnectionsInteractor(sqlClientRepo);
        this.saveSqlClientConnections = new SaveSqlClientConnectionsInteractor(sqlClientRepo);

        // Support Tickets use cases
        this.listTickets = new ListTicketsInteractor(ticketsRepo, cache, db::company);
        this.createTicket = new CreateTicketInteractor(ticketsRepo, cache, db::company);
        this.updateTicket = new UpdateTicketInteractor(ticketsRepo, cache, db::company);
        this.deleteTicket = new DeleteTicketInteractor(ticketsRepo, cache, db::company);

        // Unified search across notes, tickets, kanban cards and documents.
        this.search = new GlobalSearchInteractor(searchNotes, listTickets, getKanbanBoard, listDocuments);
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
        getCompany.byId(id); // throws NotFound for a stale client id; throws before the lock
        PontoApplication hit = scopedApps.get(id);
        if (hit != null) return hit;
        synchronized (lock) {
            hit = scopedApps.get(id);
            if (hit != null) return hit;
            PontoApplication scoped = new PontoApplication(
                    db.forCompany(id), companyCache, cache, scopedApps,
                    attachments, assist, embedder, reportExporter, vaultBackup);
            scopedApps.put(id, scoped);
            return scoped;
        }
    }

    @Override public int companyId() { return db.company(); }
    @Override public LocalDate today() { return Time.today(); }
    @Override public void startBackgroundWorkers() { attachments.start(); }
    @Override public void closeResources() { attachments.close(); }

    @Override public RegisterEntryUseCase registerEntry() { return registerEntry; }
    @Override public UpdateEntryUseCase updateEntry() { return updateEntry; }
    @Override public DeleteEntryUseCase deleteEntry() { return deleteEntry; }
    @Override public DeleteDayUseCase deleteDay() { return deleteDay; }
    @Override public SetDayFlagUseCase setDayFlag() { return setDayFlag; }
    @Override public InspectEntryUseCase inspectEntry() { return inspectEntry; }
    @Override public GetHomeQuery getHome() { return getHome; }
    @Override public ListEntriesQuery listEntries() { return listEntries; }
    @Override public GetBankSnapshotQuery getBankSnapshot() { return getBankSnapshot; }
    @Override public GetDayDetailsQuery getDayDetails() { return getDayDetails; }
    @Override public GenerateReportQuery generateReport() { return generateReport; }

    @Override public CreateCompanyUseCase createCompany() { return createCompany; }
    @Override public UpdateCompanyUseCase updateCompany() { return updateCompany; }
    @Override public DeleteCompanyUseCase deleteCompany() { return deleteCompany; }
    @Override public ActivateCompanyUseCase activateCompany() { return activateCompany; }
    @Override public ListCompaniesQuery listCompanies() { return listCompanies; }
    @Override public GetCompanyQuery getCompany() { return getCompany; }

    @Override public CreateNoteUseCase createNote() { return createNote; }
    @Override public UpdateNoteUseCase updateNote() { return updateNote; }
    @Override public MoveNoteUseCase moveNote() { return moveNote; }
    @Override public DeleteNoteUseCase deleteNote() { return deleteNote; }
    @Override public ManageNoteTagsUseCase manageNoteTags() { return manageNoteTags; }
    @Override public ManageTagsUseCase manageTags() { return manageTags; }
    @Override public ManageFoldersUseCase manageFolders() { return manageFolders; }
    @Override public RestoreNoteRevisionUseCase restoreNoteRevision() { return restoreNoteRevision; }
    @Override public ManageNoteTemplatesUseCase manageNoteTemplates() { return manageNoteTemplates; }
    @Override public GetNoteQuery getNote() { return getNote; }
    @Override public ListNotesQuery listNotes() { return listNotes; }
    @Override public SearchNotesQuery searchNotes() { return searchNotes; }
    @Override public ListNoteRevisionsQuery listNoteRevisions() { return listNoteRevisions; }
    @Override public GetNoteLinksQuery getNoteLinks() { return getNoteLinks; }
    @Override public ListTagsQuery listTags() { return listTags; }
    @Override public ListFoldersQuery listFolders() { return listFolders; }
    @Override public ListNoteTemplatesQuery listNoteTemplates() { return listNoteTemplates; }

    @Override public ManageKanbanColumnUseCase manageKanbanColumn() { return manageKanbanColumn; }
    @Override public CreateKanbanCardUseCase createKanbanCard() { return createKanbanCard; }
    @Override public UpdateKanbanCardUseCase updateKanbanCard() { return updateKanbanCard; }
    @Override public MoveKanbanCardUseCase moveKanbanCard() { return moveKanbanCard; }
    @Override public BlockKanbanCardUseCase blockKanbanCard() { return blockKanbanCard; }
    @Override public DeleteKanbanCardUseCase deleteKanbanCard() { return deleteKanbanCard; }
    @Override public GetKanbanBoardQuery getKanbanBoard() { return getKanbanBoard; }

    @Override public UploadAttachmentUseCase uploadAttachment() { return uploadAttachment; }
    @Override public DeleteAttachmentUseCase deleteAttachment() { return deleteAttachment; }
    @Override public RetryStorageJobsUseCase retryStorageJobs() { return retryStorageJobs; }
    @Override public ListAttachmentsQuery listAttachments() { return listAttachments; }
    @Override public DownloadAttachmentQuery downloadAttachment() { return downloadAttachment; }
    @Override public GetStorageStatusQuery getStorageStatus() { return getStorageStatus; }

    @Override public ListDocumentsQuery listDocuments() { return listDocuments; }
    @Override public ManageDocumentsUseCase manageDocuments() { return manageDocuments; }
    @Override public DownloadDocumentQuery downloadDocument() { return downloadDocument; }
    @Override public ManageDocTagsUseCase manageDocTags() { return manageDocTags; }

    @Override public GetDailySnapshotQuery getDailySnapshot() { return getDailySnapshot; }
    @Override public GenerateDailyDigestUseCase generateDailyDigest() { return generateDailyDigest; }

    @Override public SealVaultUseCase sealVault() { return sealVault; }
    @Override public CreateVaultItemUseCase createVaultItem() { return createVaultItem; }
    @Override public ImportVaultItemsUseCase importVaultItems() { return importVaultItems; }
    @Override public UpdateVaultItemUseCase updateVaultItem() { return updateVaultItem; }
    @Override public DeleteVaultItemUseCase deleteVaultItem() { return deleteVaultItem; }
    @Override public WipeCompanyVaultUseCase wipeCompanyVault() { return wipeCompanyVault; }
    @Override public RekeyVaultUseCase rekeyVault() { return rekeyVault; }
    @Override public GetVaultMetaQuery getVaultMeta() { return getVaultMeta; }
    @Override public ListVaultItemsQuery listVaultItems() { return listVaultItems; }
    @Override public GetVaultItemQuery getVaultItem() { return getVaultItem; }

    @Override public GetAssistStatusQuery getAssistStatus() { return getAssistStatus; }
    @Override public SuggestNoteTagsQuery suggestNoteTags() { return suggestNoteTags; }
    @Override public SuggestJustificationQuery suggestJustification() { return suggestJustification; }

    @Override public GetConfigQuery getConfig() { return getConfig; }
    @Override public UpdateConfigUseCase updateConfig() { return updateConfig; }
    @Override public GetHealthQuery getHealth() { return getHealth; }

    @Override public GetHttpClientCollectionQuery getHttpClientCollection() { return getHttpClientCollection; }
    @Override public SaveHttpClientCollectionUseCase saveHttpClientCollection() { return saveHttpClientCollection; }

    @Override public GetSqlClientConnectionsQuery getSqlClientConnections() { return getSqlClientConnections; }
    @Override public SaveSqlClientConnectionsUseCase saveSqlClientConnections() { return saveSqlClientConnections; }

    @Override public ListTicketsQuery listTickets() { return listTickets; }
    @Override public SearchProvider search() { return search; }
    @Override public CreateTicketUseCase createTicket() { return createTicket; }
    @Override public UpdateTicketUseCase updateTicket() { return updateTicket; }
    @Override public DeleteTicketUseCase deleteTicket() { return deleteTicket; }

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
