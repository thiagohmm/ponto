package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.BankDay;
import ponto.domain.model.timesheet.BankSnapshot;
import ponto.domain.model.timesheet.BankSummary;
import ponto.domain.model.timesheet.PeriodSaldo;
import java.time.YearMonth;
import java.util.List;

public interface GetBankSnapshotQuery {
    BankSummary bank();
    BankSummary bank(YearMonth ym);
    List<BankDay> bankDays(YearMonth ym);
    List<PeriodSaldo> periods(YearMonth ym, int n);
    BankSnapshot snapshot(YearMonth ym, int months);
    long monthSaldo(YearMonth ym);
    int dailyMinutes();
}