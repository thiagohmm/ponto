package ponto.application.port.in.assist;

/** Inbound ports for the AI assist context. */
public interface AssistScope {
    GetAssistStatusQuery getAssistStatus();
    SuggestNoteTagsQuery suggestNoteTags();
    SuggestJustificationQuery suggestJustification();
}
