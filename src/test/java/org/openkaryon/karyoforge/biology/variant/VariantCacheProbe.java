package org.openkaryon.karyoforge.biology.variant;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
/** Separate-process proof of cache creator lifetime and operating-system file locking. */
public final class VariantCacheProbe {
    public static void main(String[] args) throws Exception {
        if(args[0].equals("create")){var handle=VariantCache.create(Path.of(args[1]));Files.writeString(Path.of(args[2]),handle.directory()+"\n"+handle.token()+"\n");return;}
        if(args[0].equals("read")) {
            try(var store=VariantStore.reopen(Path.of(args[1]),new VariantCache.Handle(Path.of(args[2]),args[3]),()->{})) {
                if(store.rows()!=4 || !store.value(0,store.schema().indexOf("SYMBOL"),()->{}).equals("GENE_B") || !store.value(3,store.schema().indexOf("ID"),()->{}).equals("model-four"))throw new AssertionError("Fresh worker changed retained variant data");store.detach();return;
            }
        }
        if(args[0].equals("busy"))try(var lease=VariantCache.acquire(new VariantCache.Handle(Path.of(args[1]),args[2]))){throw new AssertionError("Another process acquired an active lease");}
        catch(IOException expected){if(!expected.getMessage().contains("in use"))throw expected;return;}
        else throw new IllegalArgumentException("Unknown owned cache probe operation");
    }
}
