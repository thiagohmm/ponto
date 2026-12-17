package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.notes.*;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.EmbeddingPort;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.usecase.notes.*;

/** Composition root for the notes (knowledge base) context. */
final class NotesWiring {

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

    NotesWiring(Db db, NotesRepository repo, AttachmentRepository attachments,
                ReadCachePort cache, EmbeddingPort embedder) {
        this.createNote = new CreateNoteInteractor(repo, cache, db::company);
        this.updateNote = new UpdateNoteInteractor(repo, cache, db::company);
        this.moveNote = new MoveNoteInteractor(repo, cache, db::company);
        this.deleteNote = new DeleteNoteInteractor(db, repo, attachments, cache, db::company);
        this.manageNoteTags = new ManageNoteTagsInteractor(repo, cache, db::company);
        this.manageTags = new ManageTagsInteractor(repo, cache, db::company);
        this.manageFolders = new ManageFoldersInteractor(db, repo, cache, db::company);
        this.restoreNoteRevision = new RestoreNoteRevisionInteractor(repo, cache, db::company);
        this.manageNoteTemplates = new ManageNoteTemplatesInteractor(repo, cache, db::company);
        this.getNote = new GetNoteInteractor(repo);
        this.listNotes = new ListNotesInteractor(repo, cache, db::company);
        this.searchNotes = new SearchNotesInteractor(repo, embedder);
        this.listNoteRevisions = new ListNoteRevisionsInteractor(repo);
        this.getNoteLinks = new GetNoteLinksInteractor(repo);
        this.listTags = new ListTagsInteractor(repo, cache, db::company);
        this.listFolders = new ListFoldersInteractor(repo, cache, db::company);
        this.listNoteTemplates = new ListNoteTemplatesInteractor(repo, cache, db::company);
    }

    CreateNoteUseCase createNote() { return createNote; }
    UpdateNoteUseCase updateNote() { return updateNote; }
    MoveNoteUseCase moveNote() { return moveNote; }
    DeleteNoteUseCase deleteNote() { return deleteNote; }
    ManageNoteTagsUseCase manageNoteTags() { return manageNoteTags; }
    ManageTagsUseCase manageTags() { return manageTags; }
    ManageFoldersUseCase manageFolders() { return manageFolders; }
    RestoreNoteRevisionUseCase restoreNoteRevision() { return restoreNoteRevision; }
    ManageNoteTemplatesUseCase manageNoteTemplates() { return manageNoteTemplates; }
    GetNoteQuery getNote() { return getNote; }
    ListNotesQuery listNotes() { return listNotes; }
    SearchNotesQuery searchNotes() { return searchNotes; }
    ListNoteRevisionsQuery listNoteRevisions() { return listNoteRevisions; }
    GetNoteLinksQuery getNoteLinks() { return getNoteLinks; }
    ListTagsQuery listTags() { return listTags; }
    ListFoldersQuery listFolders() { return listFolders; }
    ListNoteTemplatesQuery listNoteTemplates() { return listNoteTemplates; }
}
