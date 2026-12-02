package ponto.domain.model;


import ponto.application.port.out.ObjectStorePort;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.domain.exception.Problema;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Files;
import ponto.domain.exception.StorageFailure;
import ponto.TestDb;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class AttachmentsTest {
    @TempDir Path dir;
    static class Store implements ObjectStorePort {
        final Map<String,byte[]> data=new ConcurrentHashMap<>();
        volatile boolean fail;
        volatile CountDownLatch entered,release;
        public boolean up(){return !fail;}
        public void ensureBucket(){check();}
        public void put(String key,byte[] bytes,String type){
            if(entered!=null){entered.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
            check();data.put(key,bytes);
        }
        public byte[] get(String key){check();return data.get(key);}
        public void delete(String key){check();data.remove(key);}
        private void check(){if(fail)throw new Problema("offline");}
    }
    @Test void failedUploadSurvivesRestartAndRetriesAreBounded() {
        String url=TestDb.freshUrl();Store store=new Store();store.fail=true;
        int note;
        try(Db db=Db.open(dir,url);Files files=new Files(db,db.lock,store)){
            note=new PontoApplication(db).createNote().execute("nota","").id();
            assertThrows(StorageFailure.class,()->files.add(db.company(), note,"teste.txt","text/plain","abc".getBytes()));
            assertEquals(1,files.pending());
            assertEquals("failed",files.state(db.company(), files.list(db.company(), note).getFirst().id()));
            files.reconcile();files.reconcile();files.reconcile();
            db.transaction(() -> {
            try(var q=db.conn().createStatement();var rs=q.executeQuery("SELECT attempts FROM object_job")){assertTrue(rs.next());assertEquals(3,rs.getInt(1));}
            catch(Exception e){fail(e);}
            });
        }
        store.fail=false;
        try(Db db=Db.open(dir,url);Files files=new Files(db,db.lock,store)){
            files.retry();files.reconcile();
            // retry also dispatches asynchronously; the per-object lock makes both paths safe.
            var f=files.list(db.company(), note).getFirst();
            assertEquals("ready",files.state(db.company(), f.id()));assertEquals(0,files.pending());
            assertArrayEquals("abc".getBytes(),files.download(db.company(), f.id()));
            store.fail=true;files.remove(db.company(), f.id());
            assertTrue(files.list(db.company(), note).isEmpty());assertEquals(1,files.pending());
            store.fail=false;files.reconcile();assertEquals(0,files.pending());assertTrue(store.data.isEmpty());
        }
    }
    @Test void slowStorageDoesNotHoldDatabaseAndDeleteDuringUploadCleansObject() throws Exception {
        Store store=new Store();store.entered=new CountDownLatch(1);store.release=new CountDownLatch(1);
        try(Db db=TestDb.open(dir);Files files=new Files(db,db.lock,store);
            var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var service=new PontoApplication(db);var note=service.createNote().execute("nota","");
            var upload=pool.submit(()->files.add(db.company(), note.id(),"teste","text/plain",new byte[]{1}));
            assertTrue(store.entered.await(3,TimeUnit.SECONDS));
            assertEquals(0,pool.submit(() -> { return service.listEntries().count(); }).get(1,TimeUnit.SECONDS));
            db.transaction(()->{files.scheduleNoteDeletion(db.company(), note.id());service.deleteNote().execute(note.id());return null;});
            store.release.countDown();
            assertThrows(java.util.concurrent.ExecutionException.class,upload::get);
            files.reconcile();
            assertTrue(store.data.isEmpty());assertEquals(0,files.pending());
        }
    }
    @Test void noteAndCleanupIntentCommitTogether() {
        Store store=new Store();
        try(Db db=TestDb.open(dir);Files files=new Files(db,db.lock,store)) {
            var service=new PontoApplication(db);var note=service.createNote().execute("nota","");
            var f=files.add(db.company(), note.id(),"ok","text/plain",new byte[]{2});
            assertThrows(Problema.class,()->db.transaction(()->{
                files.scheduleNoteDeletion(db.company(), note.id());service.deleteNote().execute(note.id());throw new Problema("rollback");
            }));
            assertEquals(note.id(),service.getNote().byId(note.id()).id());
            assertEquals(f.id(),files.list(db.company(), note.id()).getFirst().id());assertEquals(0,files.pending());
        }
    }

    @Test void kanbanCardAttachmentRoundTripAndDelete() {
        Store store = new Store();
        try (Db db = TestDb.open(dir); Files files = new Files(db, db.lock, store)) {
            PontoApplication s = new PontoApplication(db);
            int cardId = s.createKanbanCard().execute("T", "", s.getKanbanBoard().columns().getFirst().id()).id();
            var f = files.addForCard(db.company(), cardId, "prova.txt", "text/plain", "ok".getBytes());
            assertEquals("ready", files.cardState(db.company(), f.id()));
            assertEquals(1, files.listForCard(db.company(), cardId).size());
            assertArrayEquals("ok".getBytes(), files.downloadCardFile(db.company(), f.id()));
            s.deleteKanbanCard().execute(cardId);
            assertTrue(files.listForCard(db.company(), cardId).isEmpty());
            files.reconcile();
            assertEquals(0, files.pending());
            assertTrue(store.data.isEmpty());
        }
    }
}

class AttachmentCompanyScopeTest {
    @TempDir Path dir;
    static class Store implements ObjectStorePort {
        final Map<String,byte[]> data=new ConcurrentHashMap<>();
        public boolean up(){return true;}
        public void ensureBucket(){check();}
        public void put(String key,byte[] bytes,String type){check();data.put(key,bytes);}
        public byte[] get(String key){check();return data.get(key);}
        public void delete(String key){check();data.remove(key);}
        private void check(){/* storage always up */}
    }

    @Test void facadeEnforcesCompanyIsolation() {
        try (Db db = TestDb.open(dir); Files files = new Files(db, db.lock, new Store())) {
            PontoApplication s = new PontoApplication(db);
            var b = s.createCompany().execute("Outra empresa", "", "8");
            var scopedB = s.forCompany(b.id());
            var noteB = scopedB.createNote().execute("nota B", "");
            var f = files.add(b.id(), noteB.id(), "segredo.txt", "text/plain", "segredo".getBytes());

            // Same company: everything visible.
            assertEquals(1, files.list(b.id(), noteB.id()).size());
            assertEquals("segredo", new String(files.download(b.id(), f.id())));
            assertEquals("ready", files.state(b.id(), f.id()));

            // Other company: all by-id and by-parent access is refused.
            int a = s.companyId();
            assertThrows(ponto.domain.exception.NotFound.class, () -> files.must(a, f.id()));
            assertThrows(ponto.domain.exception.NotFound.class, () -> files.download(a, f.id()));
            assertThrows(ponto.domain.exception.NotFound.class, () -> files.state(a, f.id()));
            assertTrue(files.list(a, noteB.id()).isEmpty());
            assertThrows(ponto.domain.exception.NotFound.class, () -> files.remove(a, f.id()));

            // An attachment cannot be added to a note of another company.
            var noteA = s.createNote().execute("nota A", "");
            assertThrows(ponto.domain.exception.NotFound.class, () -> files.add(b.id(), noteA.id(), "x.txt", "text/plain", new byte[]{1}));
        }
    }
}
