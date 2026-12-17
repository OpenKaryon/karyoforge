/* Scoped compatibility transforms for pinned Apache-2.0 IntelliJ and PythonCore 252.
 * Skip redundant plugin recommendations only inside the bundled notebook editor.
 * Defer the automatic pip catalogue on request, leaving explicit refresh unchanged.
 * Only KaryoForge's transient NotebookPythonSource may supply a per-file SDK.
 * Ordinary Python files, modules and other console/debugger fragments keep upstream behavior.
 */
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.jetbrains.org.objectweb.asm.*;
import org.jetbrains.org.objectweb.asm.commons.GeneratorAdapter;
import org.jetbrains.org.objectweb.asm.commons.Method;
import org.jetbrains.org.objectweb.asm.tree.*;

public final class PatchRuntime {
    static final String ADVERTISER =
            "com/intellij/openapi/updateSettings/impl/pluginsAdvertisement/PluginAdvertiserEditorNotificationProvider.class";
    static final String EDITOR = "org.openkaryon.karyoforge.notebook.editor.NotebookFileEditor";
    static final String RUN = "com/jetbrains/python/run/configuration/AbstractPythonConfigurationFragmentedEditor.class";
    static final String PIP = "com/jetbrains/python/packaging/pip/PipRepositoryManager.class";
    static final String DETAILS = "com/jetbrains/python/packaging/toolwindow/details/";
    static final String PANEL = DETAILS + "PyPackagingJcefHtmlPanel";
    static final String CONTROLLER = DETAILS + "PyPackageDescriptionController.class";
    static final String SDK = "com/jetbrains/python/sdk/PythonSdkUtil.class";
    static final String BUILTINS = "com/jetbrains/python/psi/impl/PyBuiltinCache$Companion.class";
    static final String TYPING = "com/jetbrains/python/codeInsight/typing/PyTypingTypeProvider.class";
    static final String SOURCE = "org.openkaryon.karyoforge.notebook.editor.NotebookPythonSource";
    static final Map<String, String> ORIGINAL =
            Map.of(RUN, "2d7a6ef856cf561eb0c1c9f8cb1b8567dc6fff794280c4e07d813488b95524b0",
                    PIP, "d2b0e6d77151d9b1e1514dd3e0bcffdc72e4bfbe60aed3d76c44e41b6efa802e",
                    SDK, "66e829dfcfdec01c205c2ff52735201e862da96d62cc10c750c37baf9fa5a674", BUILTINS,
                    "538b58706a15d297e86c1d8fc042e391715032031fd659cd26b823bb0c57a24f", TYPING,
                    "9a55c71f52fefd19dbe74246aaddf3fc034bb83091dff2ae67ef80f814bc095c");
    static final Map<String, String> PATCHED =
            Map.of(RUN, "7e156d0f1966752844c2f15d54c98fa3ca4d63fa91420e32476c8d4e5c451c39",
                    PIP, "e9f080ebb10bd706b6b3c28c10fc863313ae850361ac90d561beb6816c725294",
                    SDK, "e48a3a93cfdae11750af77dfc7495ff3a037535a9e8d1857cb88fb8dd10ecfb2", BUILTINS,
                    "a79be2968c8a6a5335c0d9fd39408da39fe23b6965214b8d6d958314cbee2cd0", TYPING,
                    "4d536773b660c3c4fac6d683fc89aee9e26afd9659a5300dd75e38cf38c03b3d");
    static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }
    static byte[] read(ZipFile jar, ZipEntry entry) throws IOException {
        try (InputStream stream = jar.getInputStream(entry)) {
            return stream.readAllBytes();
        }
    }
    static final Type E = Type.getObjectType("com/intellij/psi/PsiElement");
    static final Type F = Type.getObjectType("com/intellij/psi/PsiFile");
    static final Type KEY = Type.getObjectType("com/intellij/openapi/util/Key");
    static final Type S = Type.getObjectType("com/intellij/openapi/projectRoots/Sdk");
    static final Type UTIL = Type.getObjectType("com/jetbrains/python/sdk/PythonSdkUtil");
    static final Type CONSOLE = Type.getObjectType("com/jetbrains/python/console/PydevConsoleRunner");
    static final Type FRAGMENT = Type.getObjectType("com/jetbrains/python/psi/impl/PyExpressionCodeFragmentImpl");
    static final Type EXPR = Type.getObjectType("com/jetbrains/python/psi/PyExpression");
    static final Type STMT = Type.getObjectType("com/jetbrains/python/psi/PyExpressionStatement");
    static final Method CONTEXT_FILE =
            new Method("getKaryoForgeNotebookContextFile", "(Lcom/intellij/psi/PsiElement;)Lcom/intellij/psi/PsiFile;");
    static final Method FACTORY = new Method("karyoforgeCreateTypeExpression",
            "(Ljava/lang/String;Lcom/intellij/psi/PsiElement;)Lcom/jetbrains/python/psi/PyExpression;");
    static final Method CONTAINING = new Method("getContainingFile", "()Lcom/intellij/psi/PsiFile;");
    static final Method CONTEXT = new Method("getContext", "()Lcom/intellij/psi/PsiElement;");
    static final Method COPY_DATA =
            new Method("getCopyableUserData", "(Lcom/intellij/openapi/util/Key;)Ljava/lang/Object;");

    // Two bounded passes avoid touching console SDK metadata at all outside notebook contexts.
    static void emitContextFileHelper(ClassWriter writer) {
        var g = new GeneratorAdapter(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, CONTEXT_FILE, null, null, writer);
        Label no = g.newLabel(), scan = g.newLabel(), found = g.newLabel(), searchSdk = g.newLabel(),
              sourceFallback = g.newLabel();
        g.loadArg(0);
        g.ifNull(no);
        g.loadArg(0);
        g.invokeInterface(E, CONTAINING);
        int root = g.newLocal(F);
        g.storeLocal(root);
        int current = g.newLocal(F);
        g.loadLocal(root);
        g.storeLocal(current);
        int depth = g.newLocal(Type.INT_TYPE);
        g.push(0);
        g.storeLocal(depth);
        int context = g.newLocal(E), next = g.newLocal(F), source = g.newLocal(F);
        g.mark(scan);
        g.loadLocal(current);
        g.ifNull(no);
        g.loadLocal(depth);
        g.push(32);
        g.ifICmp(GeneratorAdapter.GE, no);
        g.loadLocal(current);
        g.invokeVirtual(Type.getType(Object.class), new Method("getClass", "()Ljava/lang/Class;"));
        g.invokeVirtual(Type.getType(Class.class), new Method("getName", "()Ljava/lang/String;"));
        g.push(SOURCE);
        g.invokeVirtual(Type.getType(String.class), new Method("equals", "(Ljava/lang/Object;)Z"));
        g.ifZCmp(GeneratorAdapter.NE, found);
        g.loadLocal(current);
        g.invokeInterface(E, CONTEXT);
        g.storeLocal(context);
        g.loadLocal(context);
        g.ifNull(no);
        g.loadLocal(context);
        g.invokeInterface(E, CONTAINING);
        g.storeLocal(next);
        g.loadLocal(current);
        g.loadLocal(next);
        g.ifCmp(F, GeneratorAdapter.EQ, no);
        g.loadLocal(next);
        g.storeLocal(current);
        g.iinc(depth, 1);
        g.goTo(scan);
        g.mark(found);
        g.loadLocal(current);
        g.storeLocal(source);
        g.loadLocal(root);
        g.storeLocal(current);
        g.push(0);
        g.storeLocal(depth);
        g.mark(searchSdk);
        g.loadLocal(current);
        g.ifNull(sourceFallback);
        g.loadLocal(depth);
        g.push(32);
        g.ifICmp(GeneratorAdapter.GE, sourceFallback);
        g.loadLocal(current);
        g.getStatic(CONSOLE, "CONSOLE_SDK", KEY);
        g.invokeInterface(F, COPY_DATA);
        Label noSdk = g.newLabel();
        g.ifNull(noSdk);
        g.loadLocal(current);
        g.returnValue();
        g.mark(noSdk);
        g.loadLocal(current);
        g.loadLocal(source);
        g.ifCmp(F, GeneratorAdapter.EQ, sourceFallback);
        g.loadLocal(current);
        g.invokeInterface(E, CONTEXT);
        g.storeLocal(context);
        g.loadLocal(context);
        g.ifNull(sourceFallback);
        g.loadLocal(context);
        g.invokeInterface(E, CONTAINING);
        g.storeLocal(next);
        g.loadLocal(current);
        g.loadLocal(next);
        g.ifCmp(F, GeneratorAdapter.EQ, sourceFallback);
        g.loadLocal(next);
        g.storeLocal(current);
        g.iinc(depth, 1);
        g.goTo(searchSdk);
        g.mark(sourceFallback);
        g.loadLocal(source);
        g.returnValue();
        g.mark(no);
        g.visitInsn(Opcodes.ACONST_NULL);
        g.returnValue();
        g.endMethod();
    }
    // Preserve native expression creation outside notebooks. Inside notebooks, bind context,
    // SDK and parser dialect before parsing the annotation, then let upstream assign FRAGMENT_OWNER.
    static void emitTypeFactory(ClassWriter writer) {
        var g = new GeneratorAdapter(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, FACTORY, null, null, writer);
        Label original = g.newLabel(), unknown = g.newLabel(), levelReady = g.newLabel(), notExpression = g.newLabel();
        g.loadArg(1);
        g.invokeStatic(UTIL, CONTEXT_FILE);
        int file = g.newLocal(F);
        g.storeLocal(file);
        g.loadLocal(file);
        g.ifNull(original);
        g.newInstance(FRAGMENT);
        g.dup();
        g.loadLocal(file);
        g.invokeInterface(E, new Method("getProject", "()Lcom/intellij/openapi/project/Project;"));
        g.push("dummy.py");
        g.loadArg(0);
        g.push(false);
        g.invokeConstructor(FRAGMENT,
                new Method("<init>",
                        "(Lcom/intellij/openapi/project/Project;Ljava/lang/String;Ljava/lang/CharSequence;Z)V"));
        int fragment = g.newLocal(FRAGMENT);
        g.storeLocal(fragment);
        g.loadLocal(fragment);
        g.loadLocal(file);
        g.invokeVirtual(FRAGMENT, new Method("setContext", "(Lcom/intellij/psi/PsiElement;)V"));
        g.loadLocal(file);
        g.invokeStatic(UTIL,
                new Method("findPythonSdk", "(Lcom/intellij/psi/PsiElement;)Lcom/intellij/openapi/projectRoots/Sdk;"));
        int sdk = g.newLocal(S);
        g.storeLocal(sdk);
        g.loadLocal(fragment);
        g.getStatic(CONSOLE, "CONSOLE_SDK", KEY);
        g.loadLocal(sdk);
        g.invokeVirtual(
                FRAGMENT, new Method("putCopyableUserData", "(Lcom/intellij/openapi/util/Key;Ljava/lang/Object;)V"));
        Type level = Type.getObjectType("com/jetbrains/python/psi/LanguageLevel");
        int dialect = g.newLocal(level);
        g.loadLocal(sdk);
        g.ifNull(unknown);
        g.loadLocal(sdk);
        g.invokeStatic(Type.getObjectType("com/jetbrains/python/sdk/PythonSdkType"),
                new Method("getLanguageLevelForSdk",
                        "(Lcom/intellij/openapi/projectRoots/Sdk;)Lcom/jetbrains/python/psi/LanguageLevel;"));
        g.storeLocal(dialect);
        g.goTo(levelReady);
        g.mark(unknown);
        g.invokeStatic(level, new Method("getDefault", "()Lcom/jetbrains/python/psi/LanguageLevel;"));
        g.storeLocal(dialect);
        g.mark(levelReady);
        g.loadLocal(fragment);
        g.invokeVirtual(FRAGMENT, new Method("getViewProvider", "()Lcom/intellij/psi/FileViewProvider;"));
        g.invokeInterface(Type.getObjectType("com/intellij/psi/FileViewProvider"),
                new Method("getVirtualFile", "()Lcom/intellij/openapi/vfs/VirtualFile;"));
        g.loadLocal(dialect);
        g.invokeStatic(Type.getObjectType("com/jetbrains/python/psi/impl/PythonLanguageLevelPusher"),
                new Method("specifyFileLanguageLevel",
                        "(Lcom/intellij/openapi/vfs/VirtualFile;Lcom/jetbrains/python/psi/LanguageLevel;)V"));
        g.loadLocal(fragment);
        g.invokeVirtual(FRAGMENT, new Method("getFirstChild", "()Lcom/intellij/psi/PsiElement;"));
        int first = g.newLocal(E);
        g.storeLocal(first);
        g.loadLocal(first);
        g.instanceOf(STMT);
        g.ifZCmp(GeneratorAdapter.EQ, notExpression);
        g.loadLocal(first);
        g.checkCast(STMT);
        g.invokeInterface(STMT, new Method("getExpression", "()Lcom/jetbrains/python/psi/PyExpression;"));
        g.returnValue();
        g.mark(notExpression);
        g.visitInsn(Opcodes.ACONST_NULL);
        g.returnValue();
        g.mark(original);
        g.loadArg(0);
        g.loadArg(1);
        g.invokeStatic(Type.getObjectType("com/jetbrains/python/psi/PyUtil"),
                new Method("createExpressionFromFragment", FACTORY.getDescriptor()));
        g.returnValue();
        g.endMethod();
    }
    // 252 invokes the full index loader even with the periodic updater disabled.
    // Override only the leaf pip repository. Poetry, Conda, uv and Hatch stay intact.
    static void emitPipInit(ClassWriter writer, ClassReader reader) {
        var init = new Method("initCaches", "(Lkotlin/coroutines/Continuation;)Ljava/lang/Object;");
        var properties = Type.getObjectType("com/intellij/ide/util/PropertiesComponent");
        var g = new GeneratorAdapter(Opcodes.ACC_PUBLIC, init, null, null, writer);
        var normal = g.newLabel();
        g.invokeStatic(properties, new Method("getInstance", "()Lcom/intellij/ide/util/PropertiesComponent;"));
        g.push("karyoforge.python.defer.pip.catalogue");
        g.push(true);
        g.invokeVirtual(properties, new Method("getBoolean", "(Ljava/lang/String;Z)Z"));
        g.ifZCmp(GeneratorAdapter.EQ, normal);
        var unit = Type.getObjectType("kotlin/Unit");
        g.getStatic(unit, "INSTANCE", unit);
        g.returnValue();
        g.mark(normal);
        g.loadThis();
        g.loadArg(0);
        g.visitMethodInsn(Opcodes.INVOKESPECIAL, reader.getSuperName(), init.getName(), init.getDescriptor(), false);
        g.returnValue();
        g.endMethod();
    }

    static byte[] transform(String entry, byte[] input) throws Exception {
        String hash = sha(input);
        if (!hash.equals(ORIGINAL.get(entry)))
            throw new IllegalStateException("Unexpected pinned Python class: " + entry);
        var reader = new ClassReader(input);
        // The run editor change leaves the stack shape and existing frames intact.
        int mode = entry.equals(RUN) ? 0 : ClassWriter.COMPUTE_FRAMES;
        var writer = new ClassWriter(reader, mode | ClassWriter.COMPUTE_MAXS);
        int[] changed = {0}, sites = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor delegate = super.visitMethod(access, name, desc, signature, exceptions);
                if (entry.equals(RUN) && name.equals("addInterpreterOptions$lambda$4")
                        && desc.equals("(Lcom/jetbrains/python/run/AbstractPythonRunConfiguration;)Z")) {
                    // Imported configurations may omit these options. Normalize only the UI predicate.
                    return new MethodVisitor(Opcodes.ASM9, delegate) {
                        @Override public void visitMethodInsn(int op, String owner, String method, String type, boolean itf) {
                            super.visitMethodInsn(op, owner, method, type, itf);
                            if (op == Opcodes.INVOKEVIRTUAL && method.equals("getInterpreterOptions")
                                    && owner.equals("com/jetbrains/python/run/AbstractPythonRunConfiguration")
                                    && type.equals("()Ljava/lang/String;")) {
                                super.visitLdcInsn("");
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Objects", "toString",
                                        "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/String;", false);
                                changed[0]++;
                            }
                        }
                    };
                }
                boolean sdk = entry.equals(SDK) && name.equals("findPythonSdk")
                        && desc.equals("(Lcom/intellij/psi/PsiElement;)Lcom/intellij/openapi/projectRoots/Sdk;");
                boolean builtin = entry.equals(BUILTINS) && name.equals("findSdkForFile")
                        && desc.equals("(Lcom/intellij/psi/PsiFileSystemItem;)Lcom/intellij/openapi/projectRoots/Sdk;");
                boolean typing =
                        entry.equals(TYPING) && name.equals("toExpression") && desc.equals(FACTORY.getDescriptor());
                if (!sdk && !builtin && !typing)
                    return delegate;
                changed[0]++;
                return new MethodVisitor(Opcodes.ASM9, delegate) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        if (typing)
                            return;
                        Label original = new Label();
                        if (sdk) {
                            visitVarInsn(Opcodes.ALOAD, 0);
                            visitJumpInsn(Opcodes.IFNULL, original);
                            visitVarInsn(Opcodes.ALOAD, 0);
                            visitMethodInsn(Opcodes.INVOKESTATIC, UTIL.getInternalName(), CONTEXT_FILE.getName(),
                                    CONTEXT_FILE.getDescriptor(), false);
                            visitVarInsn(Opcodes.ASTORE, 1);
                            visitVarInsn(Opcodes.ALOAD, 1);
                            visitJumpInsn(Opcodes.IFNULL, original);
                            visitVarInsn(Opcodes.ALOAD, 1);
                            visitFieldInsn(
                                    Opcodes.GETSTATIC, CONSOLE.getInternalName(), "CONSOLE_SDK", KEY.getDescriptor());
                            visitMethodInsn(Opcodes.INVOKEINTERFACE, F.getInternalName(), COPY_DATA.getName(),
                                    COPY_DATA.getDescriptor(), true);
                            visitTypeInsn(Opcodes.CHECKCAST, S.getInternalName());
                            visitVarInsn(Opcodes.ASTORE, 2);
                            Label unavailable = new Label();
                            visitVarInsn(Opcodes.ALOAD, 2);
                            visitJumpInsn(Opcodes.IFNULL, unavailable);
                            visitVarInsn(Opcodes.ALOAD, 2);
                            visitMethodInsn(Opcodes.INVOKESTATIC, UTIL.getInternalName(), "isPythonSdk",
                                    "(Lcom/intellij/openapi/projectRoots/Sdk;)Z", false);
                            visitJumpInsn(Opcodes.IFEQ, unavailable);
                            visitVarInsn(Opcodes.ALOAD, 2);
                            visitMethodInsn(Opcodes.INVOKESTATIC, UTIL.getInternalName(), "isDisposed",
                                    "(Lcom/intellij/openapi/projectRoots/Sdk;)Z", false);
                            visitJumpInsn(Opcodes.IFNE, unavailable);
                            visitVarInsn(Opcodes.ALOAD, 2);
                            visitInsn(Opcodes.ARETURN);
                            visitLabel(unavailable);
                            visitInsn(Opcodes.ACONST_NULL);
                            visitInsn(Opcodes.ARETURN);
                        } else {
                            visitVarInsn(Opcodes.ALOAD, 1);
                            visitMethodInsn(Opcodes.INVOKESTATIC, UTIL.getInternalName(), CONTEXT_FILE.getName(),
                                    CONTEXT_FILE.getDescriptor(), false);
                            visitJumpInsn(Opcodes.IFNULL, original);
                            visitVarInsn(Opcodes.ALOAD, 1);
                            visitMethodInsn(Opcodes.INVOKESTATIC, UTIL.getInternalName(), "findPythonSdk",
                                    "(Lcom/intellij/psi/PsiElement;)Lcom/intellij/openapi/projectRoots/Sdk;", false);
                            visitInsn(Opcodes.ARETURN);
                        }
                        visitLabel(original);
                    }
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean itf) {
                        // Quoted annotations become nested expression fragments. Keep the cell as their context.
                        if (typing && owner.equals("com/jetbrains/python/psi/PyUtil")
                                && name.equals("createExpressionFromFragment")
                                && desc.equals(FACTORY.getDescriptor())) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                    "com/jetbrains/python/codeInsight/typing/PyTypingTypeProvider", FACTORY.getName(),
                                    desc, false);
                            sites[0]++;
                            return;
                        }
                        super.visitMethodInsn(opcode, owner, name, desc, itf);
                        if (typing && owner.equals("com/intellij/psi/impl/source/resolve/FileContextUtil")
                                && name.equals("getContextFile") && desc.equals(CONTEXT_FILE.getDescriptor())) {
                            Label keep = new Label(), done = new Label();
                            visitVarInsn(Opcodes.ALOAD, 1);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, UTIL.getInternalName(), CONTEXT_FILE.getName(),
                                    CONTEXT_FILE.getDescriptor(), false);
                            visitInsn(Opcodes.DUP);
                            visitJumpInsn(Opcodes.IFNULL, keep);
                            visitInsn(Opcodes.SWAP);
                            visitInsn(Opcodes.POP);
                            visitJumpInsn(Opcodes.GOTO, done);
                            visitLabel(keep);
                            visitInsn(Opcodes.POP);
                            visitLabel(done);
                            sites[0]++;
                        }
                    }
                };
            }
            @Override
            public void visitEnd() {
                if (entry.equals(PIP)) {
                    emitPipInit(writer, reader);
                    changed[0]++;
                }
                if (entry.equals(SDK))
                    emitContextFileHelper(writer);
                if (entry.equals(TYPING))
                    emitTypeFactory(writer);
                super.visitEnd();
            }
        }, entry.equals(RUN) ? 0 : ClassReader.SKIP_FRAMES);
        if (changed[0] != 1 || entry.equals(TYPING) && sites[0] != 2)
            throw new IllegalStateException("Unexpected Python transform sites: " + entry);
        byte[] result = writer.toByteArray();
        if (!sha(result).equals(PATCHED.get(entry)))
            throw new IllegalStateException("Unexpected transform output: " + entry + " " + sha(result));
        return result;
    }

    // PythonCore unconditionally creates JCEF even for local distributions.
    // Replace only the description view. Keep the upstream tool window, actions,
    // service, selection listener and disposal ownership. Never load remote HTML.
    static byte[] packageView(String entry, byte[] original) throws Exception {
        boolean controller = entry.equals(CONTROLLER);
        String expected = controller ? "47f4e202fbcdbd6c0fd8689b92a6fcbd4c2a73da03cd39799cb68b342ab92377"
                                     : "b893843341f2cdffbe63e5c094d1ee84b97d12dddd320c0ec7d8158b95fe3243";
        if (!expected.equals(sha(original))) throw new IllegalStateException("Unexpected package view: " + entry);
        var writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        if (controller) {
            var remap = new org.jetbrains.org.objectweb.asm.commons.SimpleRemapper("com/intellij/ui/jcef/JCEFHtmlPanel", PANEL);
            new ClassReader(original).accept(new org.jetbrains.org.objectweb.asm.commons.ClassRemapper(writer, remap), 0);
        } else {
            // Emit the small ABI used by the controller and its details coroutine.
            Type text = Type.getType(javax.swing.JTextArea.class);
            Type scroll = Type.getType(javax.swing.JScrollPane.class);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                    PANEL, null, text.getInternalName(), new String[]{"com/intellij/openapi/Disposable"});
            var init = new GeneratorAdapter(Opcodes.ACC_PUBLIC,
                    new Method("<init>", "(Lcom/intellij/openapi/project/Project;)V"), null, null, writer);
            init.loadThis();
            init.invokeConstructor(text, new Method("<init>", "()V"));
            for (String setter : List.of("setEditable", "setLineWrap", "setWrapStyleWord")) {
                init.loadThis();
                init.push(!setter.equals("setEditable"));
                init.invokeVirtual(text, new Method(setter, "(Z)V"));
            }
            init.returnValue();
            init.endMethod();

            var component = new GeneratorAdapter(Opcodes.ACC_PUBLIC,
                    new Method("getComponent", "()Ljavax/swing/JComponent;"), null, null, writer);
            component.newInstance(scroll);
            component.dup();
            component.loadThis();
            component.invokeConstructor(scroll, new Method("<init>", "(Ljava/awt/Component;)V"));
            component.returnValue();
            component.endMethod();

            var html = new GeneratorAdapter(Opcodes.ACC_PUBLIC,
                    new Method("setHtml", "(Ljava/lang/String;)V"), null, null, writer);
            html.loadThis();
            html.loadArg(0);
            html.push(true);
            Type strings = Type.getObjectType("com/intellij/openapi/util/text/StringUtil");
            html.invokeStatic(strings, new Method("stripHtml", "(Ljava/lang/String;Z)Ljava/lang/String;"));
            html.invokeStatic(strings, new Method("unescapeXmlEntities", "(Ljava/lang/String;)Ljava/lang/String;"));
            html.invokeVirtual(text, new Method("setText", "(Ljava/lang/String;)V"));
            html.loadThis();
            html.push(0);
            html.invokeVirtual(text, new Method("setCaretPosition", "(I)V"));
            html.returnValue();
            html.endMethod();

            var dispose = new GeneratorAdapter(Opcodes.ACC_PUBLIC, new Method("dispose", "()V"), null, null, writer);
            dispose.returnValue();
            dispose.endMethod();
            writer.visitEnd();
        }
        byte[] result = writer.toByteArray();
        String patched = controller ? "a84f561c8eb229b6bba4dd41379e63787d6fc79107459f28defaff5bafe8c527"
                                    : "f1b3712618d3b5461af363e4257b72835d0d3d62842eb280c798ebbc1bbe7206";
        if (!patched.equals(sha(result))) throw new IllegalStateException("Unexpected package view output: " + entry);
        return result;
    }

    // The pinned callback renders a suggestion after file-level matching. A single
    // JSON file can also have other editors, so check the actual editor argument.
    static byte[] patchAdvertiser(byte[] bytes) throws Exception {
        if (!sha(bytes).equals("e6d6ec81ab2d3087266758814b1a6ec72f8b558bcb72c0b5a28c96d4bf7c408e"))
            throw new IllegalStateException("Unexpected notification provider");
        var reader = new ClassReader(bytes);
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] changed = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                var original = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!name.equals("collectNotificationData$lambda$3")) return original;
                String prefix = "Lcom/intellij/openapi/updateSettings/impl/pluginsAdvertisement/";
                String expected = "(" + prefix + "PluginSuggestion;Lcom/intellij/openapi/project/Project;"
                        + prefix + "PluginAdvertiserEditorNotificationProvider$AdvertiserSuggestion;"
                        + "Lcom/intellij/openapi/fileEditor/FileEditor;)Lcom/intellij/ui/EditorNotificationPanel;";
                if ((access & Opcodes.ACC_STATIC) == 0 || !descriptor.equals(expected))
                    throw new IllegalStateException("Unexpected notification callback");
                changed[0]++;
                return new MethodVisitor(Opcodes.ASM9, original) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        var upstream = new Label();
                        visitVarInsn(Opcodes.ALOAD, 3);
                        visitJumpInsn(Opcodes.IFNULL, upstream);
                        visitLdcInsn(EDITOR);
                        visitVarInsn(Opcodes.ALOAD, 3);
                        visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false);
                        visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getName", "()Ljava/lang/String;", false);
                        visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false);
                        visitJumpInsn(Opcodes.IFEQ, upstream);
                        visitInsn(Opcodes.ACONST_NULL);
                        visitInsn(Opcodes.ARETURN);
                        visitLabel(upstream);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                };
            }
        }, 0);
        if (changed[0] != 1) throw new IllegalStateException("Missing or duplicate notification callback");
        byte[] result = writer.toByteArray();
        if (!sha(result).equals("243540156f6891bdf228e4874586ce3accd6765f59bc001f41cc2f5789c672e9"))
            throw new IllegalStateException("Unexpected notification transform: " + sha(result));
        return result;
    }

    static final String DASHBOARD = "git4idea/ui/branch/dashboard/FilteringBranchesTree.class";

    // This synchronous Swing tree is already populated. TreeUtil.expandAll attempts a
    // platform read action, which is forbidden in launchOnShow's UI coroutine.
    // A deeply grouped 5,000-branch repository can take half a second on the EDT.
    // Use the platform's compact initial view earlier. Restored tree state bypasses this code.
    static byte[] patchDashboard(byte[] input) throws Exception {
        if (!sha(input).equals("aa8aa641c0c62d2010bd99453581764ac2758094d28f64414d6ddd66d7d2f25b"))
            throw new IllegalStateException("Unexpected Git dashboard class");
        var reader = new ClassReader(input);
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES);
        var expand = new Method("karyoforgeExpandRows", "(Ljavax/swing/JTree;)V");
        int[] calls = {0};
        int[] limits = {0};
        int[] initial = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                var original = super.visitMethod(access, name, desc, signature, exceptions);
                if (name.equals("updateTree") && desc.equals("()V")) {
                    // launchOnShow may run before Git has supplied any branches.
                    // Keep the first restore pending until a group has children.
                    return new MethodVisitor(Opcodes.ASM9, original) {
                        @Override
                        public void visitFieldInsn(int opcode, String owner, String field, String type) {
                            if (opcode == Opcodes.PUTFIELD && owner.equals(reader.getClassName())
                                    && field.equals("initialUpdateDone") && type.equals("Z")) {
                                initial[0]++;
                                // Preserve an already initialized tree even when a later filter is empty.
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, "isEmptyModel", "()Z", false);
                                super.visitInsn(Opcodes.IXOR);
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitFieldInsn(Opcodes.GETFIELD, owner, field, type);
                                super.visitInsn(Opcodes.IOR);
                            }
                            super.visitFieldInsn(opcode, owner, field, type);
                        }
                    };
                }
                if (!name.equals("initDefaultTreeExpandState") || !desc.equals("()V")) return original;
                return new MethodVisitor(Opcodes.ASM9, original) {
                    @Override
                    public void visitIntInsn(int opcode, int operand) {
                        if (opcode == Opcodes.SIPUSH && operand == 30_000) {
                            limits[0]++;
                            operand = 2_000;
                        }
                        super.visitIntInsn(opcode, operand);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) {
                        if (opcode == Opcodes.INVOKESTATIC && owner.equals("com/intellij/util/ui/tree/TreeUtil")
                                && method.equals("expandAll") && descriptor.equals(expand.getDescriptor())) {
                            calls[0]++;
                            super.visitMethodInsn(opcode, reader.getClassName(), expand.getName(), descriptor, false);
                        } else super.visitMethodInsn(opcode, owner, method, descriptor, itf);
                    }
                };
            }

            @Override
            public void visitEnd() {
                var g = new GeneratorAdapter(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, expand, null, null, writer);
                var tree = Type.getType(javax.swing.JTree.class);
                int row = g.newLocal(Type.INT_TYPE);
                g.push(0);
                g.storeLocal(row);
                Label next = g.mark(), done = g.newLabel();
                // Re-read the count after each expansion to include newly visible children.
                g.loadLocal(row);
                g.loadArg(0);
                g.invokeVirtual(tree, new Method("getRowCount", "()I"));
                g.ifICmp(GeneratorAdapter.GE, done);
                g.loadArg(0);
                g.loadLocal(row);
                g.invokeVirtual(tree, new Method("expandRow", "(I)V"));
                g.iinc(row, 1);
                g.goTo(next);
                g.mark(done);
                g.returnValue();
                g.endMethod();
                super.visitEnd();
            }
        }, 0);
        if (calls[0] != 1 || limits[0] != 1 || initial[0] != 1)
            throw new IllegalStateException("Unexpected Git dashboard expansion");
        return writer.toByteArray();
    }

    static final String UPDATER = "com/jetbrains/python/sdk/PythonSdkUpdater";
    static final String UPDATE_TASK = UPDATER + "$PyUpdateSdkTask.class";
    static final String ROOTS = "com/jetbrains/python/sdk/LocalStubRoots";

    // A project refresh can start synchronously when pip has changed sys.path.
    // Keep the stub roots until the package snapshot is ready in the second phase.
    static byte[] patchSdkRefresh(String name, byte[] input) throws Exception {
        boolean task = name.equals(UPDATE_TASK);
        if (!sha(input).equals(task ? "a1b7242eddb410a3e6d178f88c196b74469e83d2836b7c439c66e6e9d022a2c3"
                                    : "64565e779ada6e7a6baaf563b2a2004cdb7d271aeedcd95921d165510d2ebbb8"))
            throw new IllegalStateException("Unexpected SDK updater " + name);
        var reader = new ClassReader(input);
        var node = new ClassNode();
        reader.accept(node, 0);
        int changed = 0;
        if (!task) {
            var source = node.methods.stream().filter(m -> m.name.equals("updateSdkPaths")).findFirst().orElseThrow();
            for (var insn : source.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(UPDATER)
                        && call.name.equals("buildSdkPaths")) {
                    // Pass the returned list to the helper, with the original sdk, force flag and project.
                    var code = new InsnList();
                    code.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    code.add(new InsnNode(Opcodes.SWAP));
                    code.add(new VarInsnNode(Opcodes.ILOAD, 7));
                    code.add(new VarInsnNode(Opcodes.ALOAD, 2));
                    code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, ROOTS, "retainStubs",
                            "(Lcom/intellij/openapi/projectRoots/Sdk;Ljava/util/List;ZLcom/intellij/openapi/project/Project;)Ljava/util/List;", false));
                    source.instructions.insert(insn, code);
                    changed++;
                }
            }
        } else {
            for (var method : node.methods) for (var insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals(UPDATER)) continue;
                if (method.name.equals("addBundledPyiStubsToInterpreterPaths")
                        && call.name.equals("changeSdkModificator")) {
                    var code = new InsnList();
                    code.add(new VarInsnNode(Opcodes.ALOAD, 1));
                    code.add(new VarInsnNode(Opcodes.ALOAD, 5));
                    code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, ROOTS, "reconcile",
                            "(Lcom/intellij/util/Processor;Lcom/intellij/openapi/projectRoots/Sdk;"
                                    + "Ljava/util/List;)Lcom/intellij/util/Processor;", false));
                    method.instructions.insertBefore(insn, code);
                    changed++;
                }
            }
        }
        if (changed != 1) throw new IllegalStateException("Unexpected SDK refresh call sites");
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3)
            throw new IllegalArgumentException("Usage: PatchRuntime <original.jar> <output.jar> [LocalStubRoots.class]");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        if (Files.isSymbolicLink(input) || Files.exists(output, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Use an original file and a new output");
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = new java.security.DigestInputStream(Files.newInputStream(input), digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        Set<String> entries = switch (HexFormat.of().formatHex(digest.digest())) {
            case "134a18a12a3860a1395dcf327667220743e6c9e8f3fa50c6604884797c93070c" -> {
                var python = new HashSet<>(ORIGINAL.keySet());
                python.add(PANEL + ".class");
                python.add(CONTROLLER);
                python.add(UPDATER + ".class");
                python.add(UPDATE_TASK);
                yield python;
            }
            case "f1791ff550fc4f42e495c1f5ab65779661d002b3c55dc4183209c207345c7bc5" -> Set.of(ADVERTISER);
            case "6857a41b5c13f49bcf60e416c07be59852faee41dc9898327240c1f01646ad78" -> Set.of(DASHBOARD);
            default -> throw new IllegalStateException("Unexpected runtime archive");
        };
        try (ZipFile source = new ZipFile(input.toFile())) {
            Map<String, byte[]> replacements = new HashMap<>();
            for (String name : entries) {
                ZipEntry entry = source.getEntry(name);
                if (entry == null)
                    throw new IllegalStateException("Missing " + name);
                byte[] bytes = read(source, entry);
                if (name.equals(UPDATE_TASK) || name.equals(UPDATER + ".class"))
                    replacements.put(name, patchSdkRefresh(name, bytes));
                else if (name.equals(DASHBOARD))
                    replacements.put(name, patchDashboard(bytes));
                else if (name.equals(CONTROLLER) || name.equals(PANEL + ".class"))
                    replacements.put(name, packageView(name, bytes));
                else
                    replacements.put(name, name.equals(ADVERTISER) ? patchAdvertiser(bytes) : transform(name, bytes));
            }
            Set<String> seen = new HashSet<>();
            for (ZipEntry entry : Collections.list(source.entries())) {
                if (!seen.add(entry.getName())) throw new IllegalStateException("Duplicate archive entry");
                String name = entry.getName().toUpperCase(Locale.ROOT);
                if (name.startsWith("META-INF/")
                        && (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA")))
                    throw new IllegalStateException("Refuse signed JAR");
            }
            try (ZipOutputStream target =
                            new ZipOutputStream(Files.newOutputStream(output, StandardOpenOption.CREATE_NEW))) {
                if (entries.contains(UPDATE_TASK)) {
                    byte[] helper = Files.readAllBytes(Path.of(args[2]));
                    if (seen.contains(ROOTS + ".class") ||
                            !sha(helper).equals("c3b218536218f0dbaab2fd0c60f852db92395d8ec5a21ad71032a5f2f9d92d07"))
                        throw new IllegalStateException("Unexpected local SDK helper");
                    var extra = new ZipEntry(ROOTS + ".class");
                    extra.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
                    target.putNextEntry(extra);
                    target.write(helper);
                    target.closeEntry();
                }
                // The platform finds templates by enumerating the directory resource.
                // The JDK ZIP writer does not recreate the vendor's directory index.
                if (!entries.contains(DASHBOARD)) {
                    if (seen.contains("fileTemplates/") || seen.stream().noneMatch(n -> n.startsWith("fileTemplates/internal/")))
                        throw new IllegalStateException("Unexpected file template layout");
                    ZipEntry directory = new ZipEntry("fileTemplates/");
                    directory.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
                    directory.setMethod(ZipEntry.STORED);
                    directory.setSize(0);
                    directory.setCompressedSize(0);
                    directory.setCrc(0);
                    target.putNextEntry(directory);
                    target.closeEntry();
                }
                for (ZipEntry file : Collections.list(source.entries())) {
                    ZipEntry copy = new ZipEntry(file.getName());
                    // The DOS epoch itself triggers a zone-dependent extended timestamp in JDK 21.
                    copy.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
                    byte[] data = file.isDirectory()                   ? new byte[0]
                            : replacements.containsKey(file.getName()) ? replacements.get(file.getName())
                                                                       : read(source, file);
                    copy.setMethod(file.getMethod());
                    if (file.getMethod() == ZipEntry.STORED) {
                        CRC32 crc = new CRC32();
                        crc.update(data);
                        copy.setSize(data.length);
                        copy.setCompressedSize(data.length);
                        copy.setCrc(crc.getValue());
                    }
                    target.putNextEntry(copy);
                    target.write(data);
                    target.closeEntry();
                }
            }
            for (var entry : replacements.entrySet()) System.out.println(entry.getKey() + " " + sha(entry.getValue()));
        }
    }
}
