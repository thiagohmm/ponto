package ponto.bootstrap;

import ponto.application.port.in.assist.*;
import ponto.application.port.out.AiAssistPort;
import ponto.application.usecase.assist.*;

/** Composition root for the AI assist context. */
final class AssistWiring {

    private final GetAssistStatusQuery getAssistStatus;
    private final SuggestNoteTagsQuery suggestNoteTags;
    private final SuggestJustificationQuery suggestJustification;

    AssistWiring(AiAssistPort assist) {
        this.getAssistStatus = new GetAssistStatusInteractor(assist);
        this.suggestNoteTags = new SuggestNoteTagsInteractor(assist);
        this.suggestJustification = new SuggestJustificationInteractor(assist);
    }

    GetAssistStatusQuery getAssistStatus() { return getAssistStatus; }
    SuggestNoteTagsQuery suggestNoteTags() { return suggestNoteTags; }
    SuggestJustificationQuery suggestJustification() { return suggestJustification; }
}
