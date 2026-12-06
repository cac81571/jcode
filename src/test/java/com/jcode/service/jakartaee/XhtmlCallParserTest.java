package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.XhtmlCallParser.Binding;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XhtmlCallParserTest {

    @Test
    void extractsActionsAndIgnoresComments() {
        String xhtml = """
                <html>
                <!-- <h:commandButton action="#{orderBean.ignored}" /> -->
                <f:viewAction action="#{orderBean.init}" />
                <h:commandButton id="searchBtn" value="検索" action="#{orderBean.search}" />
                <p:commandButton value="削除" actionListener="#{orderBean.delete(item.id)}" />
                <h:commandButton value="登録" action="#{orderBean.register}" />
                <h:commandLink value="CSV出力" action="#{legacyReport.export}" />
                <h:commandLink value="詳細へ" action="orderDetail" />
                </html>
                """;
        List<Binding> bindings = XhtmlCallParser.parse(Path.of("orderList.xhtml"), xhtml);
        assertEquals(5, bindings.size());
        assertTrue(bindings.stream().anyMatch(b ->
                "orderBean".equals(b.bean()) && "search".equals(b.method()) && "検索".equals(b.node().col3())));
        assertTrue(bindings.stream().anyMatch(b ->
                "orderBean".equals(b.bean()) && "delete".equals(b.method()) && "削除".equals(b.node().col3())));
        assertTrue(bindings.stream().noneMatch(b -> "ignored".equals(b.method())));
        assertTrue(bindings.stream().noneMatch(b -> "orderDetail".equals(b.method())));
    }
}
