package ponto.application.port.in.notes;

import ponto.domain.model.notes.Folder;
import java.util.List;

public interface ListFoldersQuery {
    List<Folder> execute();
}
