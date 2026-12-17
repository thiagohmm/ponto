package ponto.application.usecase.notes;

import ponto.application.port.in.notes.SearchNotesQuery;
import ponto.application.port.out.EmbeddingPort;
import ponto.application.port.out.NotesRepository;
import ponto.domain.exception.NotFound;
import ponto.domain.model.notes.Note;
import ponto.domain.model.notes.NoteSearchHit;

import java.util.*;

public final class SearchNotesInteractor implements SearchNotesQuery {
    private final NotesRepository repo;
    private final EmbeddingPort embedder;

    public SearchNotesInteractor(NotesRepository repo, EmbeddingPort embedder) {
        this.repo = repo;
        this.embedder = embedder;
    }

    @Override
    public List<Note> execute(String q, String mode) {
        String needle = q == null ? "" : q.trim();
        if (needle.isEmpty()) return List.of();
        boolean semantic = "semantic".equals(mode) || "hybrid".equals(mode);
        List<Note> text = repo.list(needle);
        if (!semantic || embedder == null) return text;
        List<Float> v;
        try {
            v = embedder.embedOne(needle);
        } catch (RuntimeException e) {
            return text;
        }
        if (v == null || v.isEmpty()) return text;
        List<NoteSearchHit> hits = repo.searchEmbeddings(v, 25);
        if (hits.isEmpty()) return text;
        Map<Integer, Note> byId = new HashMap<>();
        List<Note> out = new ArrayList<>();
        for (NoteSearchHit hit : hits) {
            if (byId.get(hit.id()) == null) {
                try { byId.put(hit.id(), repo.byId(hit.id())); } catch (NotFound e) { continue; }
            }
            out.add(byId.get(hit.id()));
        }
        if ("semantic".equals(mode)) return out;
        Set<Integer> seen = new HashSet<>();
        for (Note n : out) seen.add(n.id());
        for (Note n : text) if (seen.add(n.id())) out.add(n);
        return out;
    }
}
