package org.openkaryon.karyoforge.biology.icons;

import com.intellij.ide.FileIconProvider;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.lang.Language;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.ui.scale.JBUIScale;
import javax.swing.Icon;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

public final class BiologyFileIconProviderTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    @Override protected LightProjectDescriptor getProjectDescriptor(){
        if(descriptor==null){var original=super.getProjectDescriptor();descriptor=new LightProjectDescriptor(){
            @Override public OpenProjectTask getOpenProjectOptions(){return original.getOpenProjectOptions();}
        };}return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    private static LightVirtualFile unreadable(String name){
        return new LightVirtualFile(name,PlainTextFileType.INSTANCE,"retained source"){
            @Override public java.io.InputStream getInputStream(){throw new AssertionError("A format icon must not open source data.");}
            @Override public byte[] contentsToByteArray(){throw new AssertionError("A format icon must not load source data.");}
        };
    }
    public void testRegisteredProviderHandlesCompressedNamesWithoutDocumentsOrDataReads(){
        var provider=ExtensionPointName.<FileIconProvider>create("com.intellij.fileIconProvider").getExtensionList().stream()
                .filter(BiologyFileIconProvider.class::isInstance).findFirst().orElseThrow();
        String[] names={"reference.FASTA.GZ","reads.FASTQ.BGZ","variants.VCF.BGZIP","genes.GFF3.gz","genes.GTF","intervals.BED.bgz","reads.BAM","reads.CRAM","variants.BCF","cells.H5AD"};
        for(String name:names){
            var file=unreadable(name);assertNotNull(name,provider.getIcon(file,0,getProject()));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertEquals("retained source",file.getContent().toString());
        }
    }
    public void testOwningLanguageFoldersAndUnrelatedFormatsKeepTheirOwnIcons() throws Exception {
        var languageType=new LanguageFileType(Language.ANY){
            @Override public String getName(){return "Owned language type";}
            @Override public String getDescription(){return "A test-owned language association";}
            @Override public String getDefaultExtension(){return "fasta";}
            @Override public Icon getIcon(){return com.intellij.icons.AllIcons.FileTypes.Text;}
        };
        var provider=new BiologyFileIconProvider();
        var owned=new LightVirtualFile("owned.fasta",languageType,"saved");
        assertNull(provider.getIcon(owned,0,getProject()));assertSame(languageType,owned.getFileType());
        assertNull(provider.getIcon(myFixture.getTempDirFixture().findOrCreateDir("folder.fasta"),0,getProject()));
        for(String name:new String[]{"plain.csv","table.tsv","output.log","unknown.gz","archive.fasta.zip","reads.bam.gz",".gitignore"})
            assertNull(name,provider.getIcon(unreadable(name),0,getProject()));
    }
    public void testNativeGlyphsRemainDistinctVisibleAndClippedAtBothUiScales() throws Exception {
        float previous=JBUIScale.scale(1f);
        try{
            for(float scale:new float[]{1,2}){
                JBUIScale.setUserScaleFactorForTest(scale);
                for(Color color:new Color[]{Color.BLACK,Color.WHITE}){
                    var hashes=new HashSet<Integer>();
                    for(var kind:BiologyIconKind.values()){
                        var icon=BiologyFormatIcon.forKind(kind);int size=Math.round(16*scale);
                        assertEquals(size,icon.getIconWidth());assertEquals(size,icon.getIconHeight());
                        var image=new BufferedImage(size+8,size+8,BufferedImage.TYPE_INT_ARGB);
                        var component=new JLabel();component.setForeground(color);var graphics=image.createGraphics();
                        try{icon.paintIcon(component,graphics,4,4);}finally{graphics.dispose();}
                        int visible=0;var pixels=image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
                        for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++){
                            int alpha=image.getRGB(x,y)>>>24;
                            if(x<4||y<4||x>=size+4||y>=size+4)assertEquals("Icon escaped its bounds",0,alpha);
                            else if(alpha>0)visible++;
                        }
                        assertTrue(kind+" is invisible",visible>16);hashes.add(java.util.Arrays.hashCode(pixels));
                    }
                    assertEquals("Format glyphs must remain distinguishable",BiologyIconKind.values().length,hashes.size());
                }
            }
            String output=System.getenv("KARYOFORGE_ICON_QA_DIR");
            if(output!=null&&!output.isBlank())writeContactSheet(Path.of(output));
        }finally{JBUIScale.setUserScaleFactorForTest(previous);}
    }
    public void testRealBinaryFileTypesExposeTheirOwnGlyphsWithoutDocuments() throws Exception {
        String[][] fixtures={{"actual.bam","/genome/bam/alignment.bam","BAM alignments"},
                {"actual.cram","/genome/cram/alignment.cram","CRAM alignments"},
                {"actual.bcf","/genome/icon-fixtures/variants.bcf","VCF / BCF variants"},
                {"signature.h5ad","","H5AD matrix"}};
        for(var entry:fixtures){
            byte[] bytes;
            if(entry[1].isEmpty())bytes=new byte[]{(byte)137,'H','D','F',13,10,26,10};
            else try(var input=getClass().getResourceAsStream(entry[1])){assertNotNull(input);bytes=input.readAllBytes();}
            var file=myFixture.getTempDirFixture().createFile(entry[0],"");
            com.intellij.openapi.application.WriteAction.run(()->file.setBinaryContent(bytes));
            assertTrue(file.getFileType().getName(),file.getFileType().isBinary());
            assertTrue(file.getFileType().getIcon() instanceof com.intellij.ui.icons.IconWithToolTip);
            assertEquals(entry[2],((com.intellij.ui.icons.IconWithToolTip)file.getFileType().getIcon()).getToolTip(false));
            assertSame(file.getFileType().getIcon(),new BiologyFileIconProvider().getIcon(file,0,getProject()));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertTrue(java.util.Arrays.equals(bytes,Files.readAllBytes(file.toNioPath())));
        }
    }
    public void testRegisteredBinaryTypingNeverInspectsContents() {
        var provider=ExtensionPointName.<com.intellij.openapi.fileTypes.impl.FileTypeOverrider>create("com.intellij.fileTypeOverrider").getExtensionList().stream()
                .filter(BiologyBinaryFileTypeOverrider.class::isInstance).findFirst().orElseThrow();
        for(String name:new String[]{"unreadable.BAM","unreadable.CRAM","unreadable.BCF","unreadable.H5AD"}){
            var file=new LightVirtualFile(name,PlainTextFileType.INSTANCE,"retained source"){
                @Override public boolean isInLocalFileSystem(){return true;}
                @Override public java.io.InputStream getInputStream(){throw new AssertionError("Binary typing must not open data.");}
                @Override public byte[] contentsToByteArray(){throw new AssertionError("Binary typing must not load data.");}
            };
            var type=provider.getOverriddenFileType(file);assertNotNull(name,type);assertTrue(type.isBinary());assertNotNull(type.getIcon());
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals("retained source",file.getContent().toString());
        }
    }
    public void testBinaryTypingPreservesExplicitAssociationsFoldersRemoteAndUnrelatedFiles() throws Exception {
        var provider=new BiologyBinaryFileTypeOverrider();var manager=com.intellij.openapi.fileTypes.FileTypeManager.getInstance();
        var file=myFixture.getTempDirFixture().createFile("explicit-user-association.cram","");
        com.intellij.openapi.application.WriteAction.run(()->manager.associatePattern(PlainTextFileType.INSTANCE,file.getName()));
        try{assertSame(PlainTextFileType.INSTANCE,manager.getFileTypeByFileName(file.getName()));assertNull(provider.getOverriddenFileType(file));assertSame(PlainTextFileType.INSTANCE,file.getFileType());}
        finally{com.intellij.openapi.application.WriteAction.run(()->manager.removeAssociation(PlainTextFileType.INSTANCE,com.intellij.openapi.fileTypes.FileTypeManager.parseFromString(file.getName())));}
        assertNull(provider.getOverriddenFileType(myFixture.getTempDirFixture().findOrCreateDir("folder.cram")));
        assertNull(provider.getOverriddenFileType(new LightVirtualFile("remote.cram",PlainTextFileType.INSTANCE,"")));
        for(String name:new String[]{"unrelated.bin","archive.cram.gz","reference.fa.bgz","plain.vcf"})
            assertNull(provider.getOverriddenFileType(myFixture.getTempDirFixture().createFile(name,"")));
    }
    private static void writeContactSheet(Path directory) throws Exception {
        Files.createDirectories(directory);var image=new BufferedImage(480,160,BufferedImage.TYPE_INT_ARGB);var g=image.createGraphics();
        try{
            for(int row=0;row<2;row++){
                g.setColor(row==0?Color.WHITE:new Color(43,45,48));g.fillRect(0,row*80,480,80);
                var label=new JLabel();label.setForeground(row==0?Color.BLACK:new Color(223,225,229));int column=0;
                for(var kind:BiologyIconKind.values()){
                    var icon=BiologyFormatIcon.forKind(kind);icon.paintIcon(label,g,16+column*58,row*80+12);
                    g.setColor(label.getForeground());g.drawString(kind.label,18+column*58,row*80+66);column++;
                }
            }
        }finally{g.dispose();}
        javax.imageio.ImageIO.write(image,"png",directory.resolve("native-icons-preview.png").toFile());
    }
}
