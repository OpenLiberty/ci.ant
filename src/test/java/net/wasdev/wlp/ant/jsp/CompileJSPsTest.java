package net.wasdev.wlp.ant.jsp;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;

import org.apache.tools.ant.BuildException;
import org.apache.tools.ant.Project;
import org.apache.tools.ant.Task;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import io.openliberty.tools.ant.install.InstallLibertyTask;
import io.openliberty.tools.ant.jsp.CompileJSPs;

public class CompileJSPsTest {

    private static final File installDir = new File("target/wlp");
    private File compileDir = new File("target/compiledJSPs");;
    // Kept after a failed compile so the server logs can be printed for diagnosis.
    private File serverTmpDir = new File("target/jspServerTmp").getAbsoluteFile();

    private static class MyProject extends Project {

        @Override
        public void log(Task t, String message, int level) {
            System.out.println(message);
        }
    }

    @BeforeClass
    public static void setup() {
        InstallLibertyTask install = new InstallLibertyTask();
        install.setProject(new MyProject());
        install.setBaseDir(installDir.getAbsolutePath());
        install.setType("webProfile7");
        install.execute();
    }

    @AfterClass
    public static void tearDown() {
        delete(installDir);
    }

    @After
    public void cleanCompileDir() {
        delete(compileDir);
        delete(serverTmpDir);
    }

    private void dumpServerLogs() {
        File logs = new File(serverTmpDir, "compileJsp/servers/defaultServer/logs");
        dumpFiles(logs, ".log");
        dumpFiles(new File(logs, "ffdc"), ".txt");
    }

    private void dumpFiles(File dir, String suffix) {
        File[] files = dir.listFiles();
        if (files == null) {
            System.out.println("DIAG: nothing found in " + dir.getAbsolutePath());
            return;
        }
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(suffix)) {
                try {
                    System.out.println("DIAG: ===== " + f.getAbsolutePath() + " =====");
                    System.out.println(new String(Files.readAllBytes(f.toPath()), "UTF-8"));
                } catch (Exception e) {
                    System.out.println("DIAG: unable to read " + f + ": " + e);
                }
            }
        }
    }

    private static void delete(File f) {
        if (f.isFile()) {
            f.delete();
        } else if (f.isDirectory()) {
            File[] files = f.listFiles();
            if (files != null) {
                for (File file : files) {
                    delete(file);
                }
            }
            f.delete();
        }
    }

    @Test
    public void testBasicCompile() throws Exception {
        URI url = CompileJSPsTest.class.getResource("/goodJsps/good.jsp").toURI();

        // Retry logic for intermittent compile failures on heavily loaded CI agents
        BuildException lastException = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                cleanCompileDir();
                createTask(url).execute();
                lastException = null;
                break;
            } catch (BuildException e) {
                lastException = e;
                dumpServerLogs();
                Thread.sleep(2000);
            }
        }
        if (lastException != null) {
            throw lastException;
        }

        File f = new File(compileDir, "_good.class");
        assertTrue("The compiled JSP should exist: " + f, f.exists());
        f = new File(compileDir, "childDir/_good.class");
        assertTrue("The compiled JSP should exist: " + f, f.exists());

        f = new File(compileDir, "_switch.class");
        assertTrue("The compiled JSP should exist: " + f, f.exists());
        f = new File(compileDir, "childDir/_switch.class");
        assertTrue("The compiled JSP should exist: " + f, f.exists());

        // On the Jenkins build, test resources with special characters in the 
        // name are not extracted from github. Only check for the existence of 
        // the class file if the JSP file exists.
        File srcJspDir = new File(url).getParentFile();
        if ((new File(srcJspDir, "X-_+.€%.jsp")).exists()) {
            f = new File(compileDir, "_X_2D__5F__2B__2E__20AC__25_.class");
            assertTrue("The compiled JSP should exist: " + f, f.exists());
            f = new File(compileDir, "childDir/_X_2D__5F__2B__2E__20AC__25_.class");
            assertTrue("The compiled JSP should exist: " + f, f.exists());
        }

        if ((new File(srcJspDir, "ÄÖÜäöüß.jsp")).exists()) {
            f = new File(compileDir, "_ÄÖÜäöüß.class");
            assertTrue("The compiled JSP should exist: " + f, f.exists());
            f = new File(compileDir, "childDir/_ÄÖÜäöüß.class");
            assertTrue("The compiled JSP should exist: " + f, f.exists());
        }
        

    }

    private CompileJSPs createTask(URI url) {
        CompileJSPs compile = new CompileJSPs();
        compile.setProject(new MyProject());
        compile.setSrcdir(new File(url).getParentFile());
        compile.setDestdir(compileDir);
        compile.setInstallDir(new File(installDir, "wlp"));
        compile.setTempdir(serverTmpDir);
        compile.setCleanup(false);
        // The web application can take about 3 minutes to start on the Windows / Java 25 CI agent,
        // and the JSP compile only begins after that.
        compile.setTimeout(420);
        return compile;
    }

    @Test(expected = BuildException.class)
    public void testCompileFailure() throws URISyntaxException {
        URI url = CompileJSPsTest.class.getResource("/badJsps/good.jsp").toURI();
        CompileJSPs task = createTask(url);
        task.setTimeout(10);
        task.execute();
    }
}
