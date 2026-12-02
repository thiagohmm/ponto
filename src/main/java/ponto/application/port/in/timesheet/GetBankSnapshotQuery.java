package ponto.application.port.in.timesheet;

import ponto.domain.model.BankDay;
import ponto.domain.model.BankSnapshot;
import ponto.domain.model.BankSummary;
import ponto.domain.model.MonthSaldo;
import java.time.YearMonth;
import java.util.List;

public interface GetBankSnapshotQuery {
    BankSummary bank();
    BankSummary bank(YearMonth ym);
    List<BankDay> bankDays(YearMonth ym);
    List<MonthSaldo> history(YearMonth ym, int months);
    BankSnapshot snapshot(YearMonth ym, int months);
    long monthSaldo(YearMonth ym);
    int dailyMinutes();
}
