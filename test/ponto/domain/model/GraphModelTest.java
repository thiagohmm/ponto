package ponto.domain.model;

import org.junit.jupiter.api.Test;
import ponto.domain.model.graph.GraphAssembler;
import ponto.domain.model.graph.GraphEdge;
import ponto.domain.model.graph.GraphNode;
import ponto.domain.model.graph.GraphView;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** GraphAssembler: dedupe, aresta órfã descartada, corte por grau determinístico. */
class GraphModelTest {

    private static GraphNode n(String kind, int id, String label) {
        return GraphNode.of(kind, id, label);
    }

    @Test void dedupesNodesAndEdgesAndDropsOrphans() {
        var nodes = List.of(
                n("note", 1, "A"), n("note", 1, "A duplicada"), n("note", 2, "B"),
                n("tag", 5, "fiscal"));
        var edges = List.of(
                new GraphEdge("note:1", "note:2", "wikilink"),
                new GraphEdge("note:1", "note:2", "wikilink"),
                new GraphEdge("note:2", "note:9", "wikilink"),
                new GraphEdge("note:7", "note:1", "wikilink"),
                new GraphEdge("note:1", "tag:5", "note-tag"));
        GraphView v = GraphAssembler.assemble(nodes, edges, 100);
        assertEquals(3, v.nodes().size());
        assertFalse(v.truncated());
        assertEquals(2, v.edges().size());
        assertTrue(v.edges().contains(new GraphEdge("note:1", "note:2", "wikilink")));
        assertTrue(v.edges().contains(new GraphEdge("note:1", "tag:5", "note-tag")));
    }

    @Test void keepsFirstNodePerKey() {
        var v = GraphAssembler.assemble(
                List.of(n("note", 1, "primeiro"), n("note", 1, "segundo")), List.of(), 10);
        assertEquals(1, v.nodes().size());
        assertEquals("primeiro", v.nodes().getFirst().label());
    }

    @Test void truncatesByDegreeWithLexicographicTieBreak() {
        var nodes = List.of(n("note", 1, "hub"), n("note", 2, "l2"), n("note", 3, "l3"),
                n("note", 4, "l4"), n("note", 5, "l5"));
        var edges = List.of(
                new GraphEdge("note:1", "note:2", "wikilink"),
                new GraphEdge("note:1", "note:3", "wikilink"),
                new GraphEdge("note:1", "note:4", "wikilink"),
                new GraphEdge("note:1", "note:5", "wikilink"));
        GraphView v = GraphAssembler.assemble(nodes, edges, 3);
        assertTrue(v.truncated());
        assertEquals(3, v.nodes().size());
        var keys = v.nodes().stream().map(GraphNode::key).toList();
        assertTrue(keys.contains("note:1"), "hub deve sobreviver");
        assertTrue(keys.contains("note:2"), "empate resolve por key lexicográfica");
        assertTrue(keys.contains("note:3"));
        assertFalse(keys.contains("note:4"));
        // Arestas refiltradas: só entre nós mantidos.
        assertEquals(2, v.edges().size());
    }

    @Test void truncationIsDeterministic() {
        var nodes = new ArrayList<GraphNode>();
        var edges = new ArrayList<GraphEdge>();
        for (int i = 1; i <= 10; i++) nodes.add(n("note", i, "n" + i));
        for (int i = 2; i <= 10; i++) edges.add(new GraphEdge("note:1", "note:" + i, "wikilink"));
        GraphView first = GraphAssembler.assemble(nodes, edges, 4);
        GraphView second = GraphAssembler.assemble(nodes, edges, 4);
        assertEquals(first.nodes(), second.nodes());
        assertEquals(first.edges(), second.edges());
        assertTrue(first.truncated());
    }

    @Test void viewsAreImmutable() {
        GraphView v = GraphAssembler.assemble(List.of(n("note", 1, "A")), List.of(), 10);
        assertThrows(UnsupportedOperationException.class, () -> v.nodes().add(n("note", 2, "B")));
        assertThrows(UnsupportedOperationException.class, () -> v.edges().add(new GraphEdge("a", "b", "x")));
    }
}