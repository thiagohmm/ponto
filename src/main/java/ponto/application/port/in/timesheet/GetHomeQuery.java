package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.HomeView;

public interface GetHomeQuery {
    HomeView execute();
}
