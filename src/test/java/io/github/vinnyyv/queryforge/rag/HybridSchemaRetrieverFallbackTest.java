package io.github.vinnyyv.queryforge.rag;

import io.github.vinnyyv.queryforge.config.AgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Redis is optional: with no vector store bean, or one that fails at runtime, schema retrieval must still find the right tables lexically */
class HybridSchemaRetrieverFallbackTest {

    private static AgentProperties props() {
        return new AgentProperties(10,
                new AgentProperties.Sql(3, 10, 200),
                new AgentProperties.BizDatasource("url", "u", "p"),
                new AgentProperties.Rag("localhost", 6380, 8, 20),
                new AgentProperties.Memory(20),
                new AgentProperties.Reflect(true, 1),
                new AgentProperties.Router(true, 7, 10));
    }

    private static List<String> tables(List<SchemaModel.SchemaDoc> docs) {
        return docs.stream().map(SchemaModel.SchemaDoc::table).distinct().toList();
    }

    @Test
    void worksWithoutVectorStoreBean() {
        ObjectProvider<RedisVectorStore> none = new StaticListableBeanFactory().getBeanProvider(RedisVectorStore.class);
        var retriever = new HybridSchemaRetriever(none, props(), TestCatalogs.sakilaLike());

        var docs = retriever.retrieve("which film category generated the most rental revenue", 8);

        assertThat(docs).isNotEmpty();
        assertThat(tables(docs)).contains("category", "payment");
    }

    @Test
    void degradesToLexicalWhenVectorStoreThrows() {
        RedisVectorStore broken = mock(RedisVectorStore.class);
        when(broken.similaritySearch(any(SearchRequest.class))).thenThrow(new RuntimeException("Connection refused"));
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("vectorStore", broken);
        var retriever = new HybridSchemaRetriever(bf.getBeanProvider(RedisVectorStore.class), props(), TestCatalogs.sakilaLike());

        var docs = retriever.retrieve("how many rentals have not been returned yet", 8);

        assertThat(docs).isNotEmpty();
        assertThat(tables(docs)).contains("rental");
    }
}
