package ponto.application.port.in;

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
import ponto.application.port.out.ReportExporterPort;
import ponto.application.port.out.VaultBackupPort;

import java.time.LocalDate;

/**
 * Inbound port registry scoped to a single company (workplace).
 * Driving adapters (Web, CLI) depend exclusively on this port interface and domain types.
 */
public interface CompanyScope {
    int companyId();
    LocalDate today();
    CompanyScope forCompany(int id);
    void startBackgroundWorkers();
    void closeResources();

    // Timesheet
    RegisterEntryUseCase registerEntry();
    UpdateEntryUseCase updateEntry();
    DeleteEntryUseCase deleteEntry();
    DeleteDayUseCase deleteDay();
    SetDayFlagUseCase setDayFlag();
    InspectEntryUseCase inspectEntry();
    GetHomeQuery getHome();
    ListEntriesQuery listEntries();
    GetBankSnapshotQuery getBankSnapshot();
    GetDayDetailsQuery getDayDetails();
    GenerateReportQuery generateReport();

    // Company
    CreateCompanyUseCase createCompany();
    UpdateCompanyUseCase updateCompany();
    DeleteCompanyUseCase deleteCompany();
    ActivateCompanyUseCase activateCompany();
    ListCompaniesQuery listCompanies();
    GetCompanyQuery getCompany();

    // Notes
    CreateNoteUseCase createNote();
    UpdateNoteUseCase updateNote();
    MoveNoteUseCase moveNote();
    DeleteNoteUseCase deleteNote();
    ManageNoteTagsUseCase manageNoteTags();
    ManageTagsUseCase manageTags();
    ManageFoldersUseCase manageFolders();
    RestoreNoteRevisionUseCase restoreNoteRevision();
    ManageNoteTemplatesUseCase manageNoteTemplates();
    GetNoteQuery getNote();
    ListNotesQuery listNotes();
    SearchNotesQuery searchNotes();
    ListNoteRevisionsQuery listNoteRevisions();
    GetNoteLinksQuery getNoteLinks();
    ListTagsQuery listTags();
    ListFoldersQuery listFolders();
    ListNoteTemplatesQuery listNoteTemplates();

    // Kanban
    ManageKanbanColumnUseCase manageKanbanColumn();
    CreateKanbanCardUseCase createKanbanCard();
    UpdateKanbanCardUseCase updateKanbanCard();
    MoveKanbanCardUseCase moveKanbanCard();
    BlockKanbanCardUseCase blockKanbanCard();
    DeleteKanbanCardUseCase deleteKanbanCard();
    GetKanbanBoardQuery getKanbanBoard();

    // Attachments / Storage
    UploadAttachmentUseCase uploadAttachment();
    DeleteAttachmentUseCase deleteAttachment();
    RetryStorageJobsUseCase retryStorageJobs();
    ListAttachmentsQuery listAttachments();
    DownloadAttachmentQuery downloadAttachment();
    GetStorageStatusQuery getStorageStatus();

    // Documents
    ListDocumentsQuery listDocuments();
    ManageDocumentsUseCase manageDocuments();
    DownloadDocumentQuery downloadDocument();
    ManageDocTagsUseCase manageDocTags();

    // Diario
    GetDailySnapshotQuery getDailySnapshot();
    GenerateDailyDigestUseCase generateDailyDigest();

    // Vault
    SealVaultUseCase sealVault();
    CreateVaultItemUseCase createVaultItem();
    ImportVaultItemsUseCase importVaultItems();
    UpdateVaultItemUseCase updateVaultItem();
    DeleteVaultItemUseCase deleteVaultItem();
    WipeCompanyVaultUseCase wipeCompanyVault();
    RekeyVaultUseCase rekeyVault();
    GetVaultMetaQuery getVaultMeta();
    ListVaultItemsQuery listVaultItems();
    GetVaultItemQuery getVaultItem();

    // Assist
    GetAssistStatusQuery getAssistStatus();
    SuggestNoteTagsQuery suggestNoteTags();
    SuggestJustificationQuery suggestJustification();

    // Config & Health
    GetConfigQuery getConfig();
    UpdateConfigUseCase updateConfig();
    GetHealthQuery getHealth();

    // HttpClient Collection
    GetHttpClientCollectionQuery getHttpClientCollection();
    SaveHttpClientCollectionUseCase saveHttpClientCollection();

    // SqlClient Connections
    GetSqlClientConnectionsQuery getSqlClientConnections();
    SaveSqlClientConnectionsUseCase saveSqlClientConnections();

    // Support Tickets
    ListTicketsQuery listTickets();
    CreateTicketUseCase createTicket();
    UpdateTicketUseCase updateTicket();
    DeleteTicketUseCase deleteTicket();

    // Unified search (notes + tickets + kanban)
    SearchProvider search();

    // Report exporter & vault backup
    ReportExporterPort reportExporter();
    VaultBackupPort vaultBackup();
}
