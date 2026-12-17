package ponto.application.port.in.notes;

/** Inbound ports for the notes (knowledge base) context. */
public interface NotesScope {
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
}
