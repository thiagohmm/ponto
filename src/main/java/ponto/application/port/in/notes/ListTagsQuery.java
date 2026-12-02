package ponto.application.port.in.notes;

import ponto.domain.model.Tag;
import java.util.List;

public interface ListTagsQuery {
    List<Tag> execute();
}
