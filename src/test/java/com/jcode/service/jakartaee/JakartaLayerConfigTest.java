package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JavaCallParser.Kind;
import com.jcode.service.jakartaee.JavaCallParser.TypeInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JakartaLayerConfigTest {

    @TempDir
    Path temp;

    @Test
    void defaultsMatchConventionalSuffixes() {
        JakartaLayerConfig cfg = JakartaLayerConfig.DEFAULT;
        assertEquals(Kind.BEAN, cfg.classify("OrderBean"));
        assertEquals(Kind.SERVICE, cfg.classify("OrderService"));
        assertEquals(Kind.SERVICE_IMPL, cfg.classify("OrderServiceImpl"));
        assertEquals(Kind.DAO, cfg.classify("OrderMapper"));
        assertEquals(Kind.DAO, cfg.classify("CustomerDao"));
        assertEquals(Kind.OTHER, cfg.classify("OrderAction"));
        assertEquals(Kind.OTHER, cfg.classify("OrderController"));
        assertEquals("OrderService", cfg.serviceKey("OrderServiceImpl"));
    }

    @Test
    void customSuffixesFromProperties() {
        Properties props = new Properties();
        props.setProperty(JakartaLayerConfig.KEY_BEAN, "Bean,Controller");
        props.setProperty(JakartaLayerConfig.KEY_SERVICE, "Service,Svc");
        props.setProperty(JakartaLayerConfig.KEY_SERVICE_IMPL, "ServiceImpl,SvcImpl");
        props.setProperty(JakartaLayerConfig.KEY_DAO, "Mapper,Repository");
        JakartaLayerConfig cfg = JakartaLayerConfig.fromProperties(props);

        assertEquals(Kind.BEAN, cfg.classify("OrderController"));
        assertEquals(Kind.SERVICE, cfg.classify("OrderSvc"));
        assertEquals(Kind.SERVICE_IMPL, cfg.classify("OrderSvcImpl"));
        assertEquals(Kind.DAO, cfg.classify("OrderRepository"));
        assertEquals(Kind.OTHER, cfg.classify("CustomerDao"));
        assertEquals("OrderSvc", cfg.serviceKey("OrderSvcImpl"));
        assertTrue(cfg.isServiceType("OrderSvc"));
        assertFalse(cfg.isDaoType("CustomerDao"));
    }

    @Test
    void missingKeysKeepDefaultsBlankClearsList() {
        Properties props = new Properties();
        props.setProperty(JakartaLayerConfig.KEY_DAO, "");
        JakartaLayerConfig cfg = JakartaLayerConfig.fromProperties(props);
        assertEquals(Kind.BEAN, cfg.classify("OrderBean"));
        assertEquals(Kind.OTHER, cfg.classify("OrderMapper"));
        assertTrue(cfg.daoSuffixes().isEmpty());
    }

    @Test
    void loadsFromProjectDotJcodeFile() throws Exception {
        Path conf = temp.resolve(".jcode").resolve("jakartaee.properties");
        Files.createDirectories(conf.getParent());
        Files.writeString(conf, """
                bean.suffixes=Bean,Controller
                dao.suffixes=Mapper
                """, StandardCharsets.UTF_8);

        // No user config → project overlays defaults only
        JakartaLayerConfig cfg = JakartaLayerConfig.resolve(temp, null);
        assertEquals(Kind.BEAN, cfg.classify("HomeController"));
        assertEquals(Kind.DAO, cfg.classify("OrderMapper"));
        assertEquals(Kind.OTHER, cfg.classify("CustomerDao"));
        // unset keys keep defaults
        assertEquals(Kind.SERVICE, cfg.classify("OrderService"));
    }

    @Test
    void userHomeConfigAppliesWhenProjectMissing() throws Exception {
        Path userHome = temp.resolve("user-home");
        Path userConf = userHome.resolve(".jcode").resolve("jakartaee.properties");
        Files.createDirectories(userConf.getParent());
        Files.writeString(userConf, """
                bean.suffixes=Bean,Controller,Action
                dao.suffixes=Mapper,Dao
                """, StandardCharsets.UTF_8);

        Path project = temp.resolve("project");
        Files.createDirectories(project);

        JakartaLayerConfig cfg = JakartaLayerConfig.resolve(project, userConf);
        assertEquals(Kind.BEAN, cfg.classify("HomeController"));
        assertEquals(Kind.BEAN, cfg.classify("LoginAction"));
        assertEquals(Kind.DAO, cfg.classify("CustomerDao"));
        assertEquals(Kind.SERVICE, cfg.classify("OrderService"));
    }

    @Test
    void projectOverridesUserKeyByKey() throws Exception {
        Path userConf = temp.resolve("user").resolve(".jcode").resolve("jakartaee.properties");
        Files.createDirectories(userConf.getParent());
        Files.writeString(userConf, """
                bean.suffixes=Bean,Controller,Action
                dao.suffixes=Mapper,Dao,DAO
                """, StandardCharsets.UTF_8);

        Path project = temp.resolve("project");
        Path projectConf = project.resolve(".jcode").resolve("jakartaee.properties");
        Files.createDirectories(projectConf.getParent());
        // Only override bean; dao should remain from user
        Files.writeString(projectConf, """
                bean.suffixes=Bean,Controller
                """, StandardCharsets.UTF_8);

        JakartaLayerConfig cfg = JakartaLayerConfig.resolve(project, userConf);
        assertEquals(Kind.BEAN, cfg.classify("HomeController"));
        assertEquals(Kind.OTHER, cfg.classify("LoginAction")); // cleared by project (no Action)
        assertEquals(Kind.DAO, cfg.classify("CustomerDao")); // from user
        assertEquals(Kind.SERVICE, cfg.classify("OrderService")); // default
    }

    @Test
    void projectBlankClearsUserList() throws Exception {
        Path userConf = temp.resolve("user").resolve(".jcode").resolve("jakartaee.properties");
        Files.createDirectories(userConf.getParent());
        Files.writeString(userConf, "dao.suffixes=Mapper,Dao\n", StandardCharsets.UTF_8);

        Path project = temp.resolve("project");
        Path projectConf = project.resolve(".jcode").resolve("jakartaee.properties");
        Files.createDirectories(projectConf.getParent());
        Files.writeString(projectConf, "dao.suffixes=\n", StandardCharsets.UTF_8);

        JakartaLayerConfig cfg = JakartaLayerConfig.resolve(project, userConf);
        assertTrue(cfg.daoSuffixes().isEmpty());
        assertEquals(Kind.OTHER, cfg.classify("OrderMapper"));
    }

    @Test
    void parserUsesCustomLayerConfig() {
        JakartaLayerConfig cfg = new JakartaLayerConfig(
                List.of("Controller"),
                List.of("Service"),
                List.of("ServiceImpl"),
                List.of("Mapper")
        );
        String source = """
                package com.example.web;
                import jakarta.inject.Inject;
                public class OrderController {
                    @Inject
                    private OrderService orderService;
                    public void search() {
                        orderService.findOrders();
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("OrderController.java"), source, cfg);
        assertEquals(Kind.BEAN, info.kind());
    }
}
