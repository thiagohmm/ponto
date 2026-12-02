package ponto.adapter.in.web;

import ponto.adapter.out.persistence.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.domain.model.*;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.in.web.Json3;
import java.nio.file.Path;
import java.net.URI;
import java.net.http.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.List;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WebTest {
    @TempDir Path dir;
    private final HttpClient client=HttpClient.newHttpClient();
    private String base;
    private HttpResponse<String> call(String method,String path,String body)throws Exception {
        var req=HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json")
                .method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(req,HttpResponse.BodyHandlers.ofString());
    }
    private Map<?,?> json(String body){return new Json3().fromJsonString(body,Map.class);}
    @Test void contextsErrorsRevisionAndExports()throws Exception {
        try(Db db=TestDb.open(dir)) {
            var service=new PontoApplication(db);
            int a=service.companyId(),b=service.createCompany().execute("B","","8").id();
            PontoApplication sa=service.forCompany(a),sb=service.forCompany(b);
            var day=LocalDate.of(2026,5,20);
            var entry=sa.registerEntry().execute(new RegisterEntryUseCase.Command(day,LocalTime.of(8,0),LocalTime.of(16,0),"web-A",false,false,false));
            var note=sa.createNote().execute("A","primeiro");
            sb.registerEntry().execute(new RegisterEntryUseCase.Command(day,LocalTime.of(9,0),LocalTime.of(10,0),"web-B",false,false,false));
            var app=new Web(service,0).application().start("127.0.0.1",0);
            base="http://127.0.0.1:"+app.port();
            try {
                var health=call("GET","/api/health",null);
                assertEquals(200,health.statusCode());
                assertEquals("nosniff",health.headers().firstValue("X-Content-Type-Options").orElse(""));
                assertEquals("DENY",health.headers().firstValue("X-Frame-Options").orElse(""));
                assertEquals("no-referrer",health.headers().firstValue("Referrer-Policy").orElse(""));
                assertEquals("camera=(), microphone=(), geolocation=()",health.headers().firstValue("Permissions-Policy").orElse(""));
                assertTrue(health.headers().firstValue("Content-Security-Policy").orElse("").startsWith("default-src 'self'"));
                assertTrue(health.headers().firstValue("Strict-Transport-Security").orElse("").contains("max-age=31536000"));
                assertTrue(health.headers().firstValue("Server").orElse("").isEmpty()||!health.headers().firstValue("Server").orElse("").contains("Jetty"));
                assertEquals(200,call("GET","/api/companies",null).statusCode());
                var me=json(call("GET","/api/me",null).body());
                assertEquals("open",me.get("user"));
                assertEquals(a,((Number)me.get("activeId")).intValue());
                assertTrue(((List<?>)me.get("companies")).size()>=2);
                assertEquals(400,call("GET","/api/entries",null).statusCode());
                assertEquals(400,call("GET","/api/entries?companyId=no",null).statusCode());
                assertEquals(404,call("GET","/api/entries/"+entry.id()+"?companyId="+b,null).statusCode());
                assertEquals(404,call("DELETE","/api/notes/"+note.id()+"?companyId="+b,null).statusCode());
                assertEquals(404,call("GET","/api/notes/"+note.id()+"/files/999/download?companyId="+b,null).statusCode());
                assertEquals("primeiro",sa.getNote().byId(note.id()).body());
                var invalid=call("POST","/api/entries?companyId="+a,"{invalid");
                assertEquals(400,invalid.statusCode());assertNotNull(invalid.headers().firstValue("X-Request-ID").orElse(null));
                String path="/api/notes/"+note.id()+"?companyId="+a;
                assertEquals(400,call("PUT",path,"{\"title\":\"A\",\"body\":\"sem revisão\"}").statusCode());
                assertEquals(200,call("PUT",path,"{\"title\":\"A\",\"body\":\"segundo\",\"revision\":1}").statusCode());
                assertEquals(409,call("PUT",path,"{\"title\":\"A\",\"body\":\"antigo\",\"revision\":1}").statusCode());
                assertEquals("segundo",sa.getNote().byId(note.id()).body());
                assertEquals(409,call("POST","/api/entries?companyId="+a,
                    "{\"dia\":\"2026-05-20\",\"tin\":\"09:00\",\"tout\":\"10:00\"}").statusCode());
                try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
                    var tasks=new java.util.ArrayList<java.util.concurrent.Future<?>>();
                    for(int i=0;i<20;i++) {
                        int company=i%2==0?a:b;
                        tasks.add(pool.submit(()->{
                            var response=call("GET","/api/entries?companyId="+company,null);
                            assertEquals(200,response.statusCode());assertTrue(response.body().contains(company==a?"web-A":"web-B"));
                            assertFalse(response.body().contains(company==a?"web-B":"web-A"));return null;
                        }));
                    }
                    for(var task:tasks)task.get();
                }
                assertEquals(a,service.companyId());
                assertEquals(200,call("PUT","/api/companies/active?companyId="+a,"{\"id\":"+b+"}").statusCode());
                assertEquals(a,service.companyId());
                var sum=json(call("GET","/api/sum?from=2026-05-20&to=2026-05-20&companyId="+a,null).body());
                assertEquals("8:00",sum.get("total"));
                String csv=call("GET","/api/export/csv?from=2026-05-20&to=2026-05-20&companyId="+a,null).body();
                assertTrue(csv.contains("8.00"));assertTrue(csv.contains("web-A"));assertFalse(csv.contains("web-B"));
                for(String kind:List.of("pdf","xls")) {
                    var request=HttpRequest.newBuilder(URI.create(base+"/api/export/"+kind+"?from=2026-05-20&to=2026-05-20&companyId="+a)).build();
                    var response=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
                    assertEquals(200,response.statusCode());
                    if(kind.equals("pdf"))try(var pdf=org.apache.pdfbox.Loader.loadPDF(response.body())) {
                        assertTrue(new org.apache.pdfbox.text.PDFTextStripper().getText(pdf).contains("web-A"));
                    }else try(var workbook=new org.apache.poi.hssf.usermodel.HSSFWorkbook(new java.io.ByteArrayInputStream(response.body()))) {
                        assertTrue(workbook.getNumberOfSheets()>0);
                        var text=new org.apache.poi.hssf.extractor.ExcelExtractor(workbook).getText();
                        assertTrue(text.contains("web-A"));assertTrue(text.contains("8.00")||text.contains("8:00"));
                    }
                }
            }finally{app.stop();}
        }
    }

    @Test void gzipOnTheWireAndNoStoreOnTheShell() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var service = new PontoApplication(db);
            int a = service.companyId();
            var sa = service.forCompany(a);
            for (int i = 0; i < 20; i++)
                sa.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2026, 6, 1).plusDays(i), LocalTime.of(9, 0), LocalTime.of(17, 0),
                    "uma justificativa longa o bastante para o gzip valer a pena", false, false, false));
            var app = new Web(service, 0).application().start("127.0.0.1", 0);
            base = "http://127.0.0.1:" + app.port();
            try {
                var req = HttpRequest.newBuilder(URI.create(base + "/api/entries?companyId=" + a))
                    .header("Accept-Encoding", "gzip").build();
                var res = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200, res.statusCode());
                assertEquals("gzip", res.headers().firstValue("Content-Encoding").orElse(""));
                try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(res.body()))) {
                    String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    assertTrue(json.contains("gzip valer a pena"));
                }
                var shell = call("GET", "/", null);
                assertEquals(200, shell.statusCode());
                assertEquals("no-store", shell.headers().firstValue("Cache-Control").orElse(""));
                // o build do React tem nome com hash: pode ficar em cache para sempre
                var index = getClass().getResourceAsStream("/public/index.html");
                assumeTrue(index != null, "web/dist não foi buildado nesta máquina");
                var asset = java.util.regex.Pattern.compile("/assets/[\\w.-]+\\.js")
                    .matcher(new String(index.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                assertTrue(asset.find());
                var file = call("GET", asset.group(), null);
                assertEquals(200, file.statusCode());
                assertEquals("public, max-age=31536000, immutable",
                    file.headers().firstValue("Cache-Control").orElse(""));
            } finally { app.stop(); }
        }
    }
}
