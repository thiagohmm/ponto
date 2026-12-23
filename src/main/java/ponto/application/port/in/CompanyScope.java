package ponto.application.port.in;

import ponto.application.port.in.alerts.AlertsScope;
import ponto.application.port.in.assist.AssistScope;
import ponto.application.port.in.company.CompanyRegistryScope;
import ponto.application.port.in.config.ConfigScope;
import ponto.application.port.in.diario.DiarioScope;
import ponto.application.port.in.documents.DocumentsScope;
import ponto.application.port.in.files.FilesScope;
import ponto.application.port.in.graph.GraphScope;
import ponto.application.port.in.httpclient.HttpClientScope;
import ponto.application.port.in.kanban.KanbanScope;
import ponto.application.port.in.monitor.MonitorScope;
import ponto.application.port.in.notes.NotesScope;
import ponto.application.port.in.sqlclient.SqlClientScope;
import ponto.application.port.in.tickets.TicketsScope;
import ponto.application.port.in.timesheet.TimesheetScope;
import ponto.application.port.in.vault.VaultScope;

import java.time.LocalDate;

/**
 * Inbound port registry scoped to a single company (workplace).
 * Driving adapters (Web, CLI) depend exclusively on this port interface and domain types.
 * Composed from per-subdomain scope interfaces.
 */
public interface CompanyScope extends
        TimesheetScope, CompanyRegistryScope, NotesScope, KanbanScope, FilesScope,
        DocumentsScope, DiarioScope, VaultScope, AssistScope, ConfigScope,
        HttpClientScope, SqlClientScope, TicketsScope, SearchScope, ExportScope, AlertsScope,
        GraphScope, MonitorScope {

    int companyId();
    LocalDate today();
    CompanyScope forCompany(int id);
    void startBackgroundWorkers();
    void closeResources();
}
