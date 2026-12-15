package org.openkaryon.karyoforge.notebook.editor;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Image;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Static SVG rebuilt before rasterization; only bounded, validated inline PNG/JPEG resources are allowed. */
final class NotebookStaticSvg {
    static final int MAX_INPUT = 1_000_000;
    private static final String NS = "http://www.w3.org/2000/svg", XLINK = "http://www.w3.org/1999/xlink";
    private static final Pattern MATPLOTLIB_DTD = Pattern.compile("<!DOCTYPE\\s+svg\\s+PUBLIC\\s+[\"']-//W3C//DTD SVG "
                    + "1\\.1//EN[\"']\\s+[\"']https?://www\\.w3\\.org/Graphics/SVG/1\\.1/DTD/svg11\\.dtd[\"']\\s*>",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> TAGS = Set.of("svg", "g", "defs", "path", "rect", "circle", "ellipse", "line",
            "polyline", "polygon", "text", "tspan", "title", "desc", "use", "clipPath", "linearGradient",
            "radialGradient", "stop", "symbol", "style", "image");
    private static final Set<String> ATTRS = Set.of("id", "x", "y", "x1", "x2", "y1", "y2", "cx", "cy", "r", "rx", "ry",
            "class", "width", "height", "viewBox", "preserveAspectRatio", "d", "points", "transform",
            "gradientTransform", "gradientUnits", "spreadMethod", "offset", "href");
    private static final Set<String> STYLE = Set.of("color", "fill", "stroke", "fill-opacity", "stroke-opacity",
            "opacity", "stroke-width", "stroke-linecap", "stroke-linejoin", "stroke-miterlimit", "stroke-dasharray",
            "stroke-dashoffset", "fill-rule", "clip-rule", "clip-path", "font-size", "font-family", "font-weight",
            "font-style", "text-anchor", "dominant-baseline", "stop-color", "stop-opacity", "display", "visibility");
    private static final Pattern NUMBER =
            Pattern.compile("[-+]?(?:[0-9]*\\.[0-9]+|[0-9]+\\.?[0-9]*)(?:[eE][-+]?[0-9]+)?");
    private static final Pattern ID = Pattern.compile("[-A-Za-z_][-A-Za-z_0-9.:]{0,127}");
    record Preview(Image image, boolean reduced, long pixels) {}
    static Preview prepare(String source, long budget) throws Exception {
        if (source.length() > MAX_INPUT || budget < 1)
            throw new IllegalArgumentException("SVG preview exceeds its source/pixel budget");
        source = MATPLOTLIB_DTD.matcher(source).replaceAll("");
        var factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        var parser = factory.newSAXParser();
        parser.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        parser.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var handler = new Builder(Math.min(1_000_000, budget));
        parser.parse(new InputSource(new StringReader(source)), handler);
        if (handler.root == null)
            throw new IllegalArgumentException("SVG root is missing");
        handler.reduced |= NotebookSvgStyles.apply(handler.root);
        handler.validateGraph(handler.root, new HashSet<>(), new int[] {0}, 0);
        Element root = handler.root;
        double[] box = numbers(root.getAttribute("viewBox"));
        double width = dimension(root.getAttribute("width"), box.length == 4 ? box[2] : 300),
               height = dimension(root.getAttribute("height"), box.length == 4 ? box[3] : 150);
        if (!(width > 0 && height > 0) || width > 1_000_000 || height > 1_000_000)
            throw new IllegalArgumentException("Invalid SVG dimensions");
        double scale = Math.min(1, Math.min(1200 / Math.max(width, height), Math.sqrt(Math.min(1_000_000, budget) / (width * height))));
        int w = Math.max(1, (int) Math.floor(width * scale)), h = Math.max(1, (int) Math.floor(height * scale));
        // Rounding a very thin image up to one pixel can exceed the remaining allowance.
        if ((long) w * h > budget) {
            if (w >= h) w = (int) (budget / h);
            else h = (int) (budget / w);
        }
        if (box.length != 4)
            root.setAttribute("viewBox", "0 0 " + width + " " + height);
        root.setAttribute("width", Integer.toString(w));
        root.setAttribute("height", Integer.toString(h));
        var transformers = TransformerFactory.newInstance();
        transformers.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        transformers.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        transformers.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        var bytes = new ByteArrayOutputStream();
        var transformer = transformers.newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        transformer.transform(new DOMSource(handler.document), new StreamResult(bytes));
        Image image = rasterize(bytes.toByteArray(), w, h);
        if (image == null || image.getWidth(null) < 1 || image.getHeight(null) < 1
                || (long) image.getWidth(null) * image.getHeight(null) > budget) {
            if (image != null)
                image.flush();
            throw new IllegalArgumentException("SVG raster exceeds preview bounds");
        }
        return new Preview(image, handler.reduced, (long) image.getWidth(null) * image.getHeight(null));
    }
    // The bundled platform images plugin registers its SVG reader at startup.
    // Ask ImageIO only for SVG and fail closed to the saved alternatives if unavailable.
    private static Image rasterize(byte[] data, int width, int height) throws IOException {
        var readers = ImageIO.getImageReadersByMIMEType("image/svg+xml");
        if (!readers.hasNext()) throw new IOException("No SVG image reader");
        var reader = readers.next();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(stream);
            // The reader consumes this stream once. The reconstructed root already has bounded dimensions.
            var result = reader.read(0);
            if (result.getWidth() != width || result.getHeight() != height) {
                result.flush();
                throw new IOException("Unexpected SVG dimensions");
            }
            return result;
        } finally { reader.dispose(); }
    }

    private static double dimension(String value, double fallback) {
        if (value.isBlank() || value.endsWith("%"))
            return fallback;
        var m = NUMBER.matcher(value);
        if (!m.lookingAt())
            return fallback;
        double n = Double.parseDouble(m.group());
        String unit = value.substring(m.end()).trim();
        return n * switch (unit) {
            case "pt" -> 96.0 / 72;
            case "in" -> 96;
            case "cm" -> 96 / 2.54;
            case "mm" -> 96 / 25.4;
            case "", "px" -> 1;
            default -> throw new IllegalArgumentException("Unsupported SVG unit");
        };
    }
    private static double[] numbers(String value) {
        var values = new ArrayList<Double>();
        var m = NUMBER.matcher(value);
        while (m.find()) {
            double n = Double.parseDouble(m.group());
            if (!Double.isFinite(n) || Math.abs(n) > 1_000_000)
                throw new IllegalArgumentException("SVG coordinate limit");
            if (values.size() >= 80_000) throw new IllegalArgumentException("Too many SVG coordinates");
            values.add(n);
        }
        return values.stream().mapToDouble(Double::doubleValue).toArray();
    }
    private static boolean local(String value) {
        return value.startsWith("#") && ID.matcher(value.substring(1)).matches();
    }
    static boolean styleProperty(String name) {
        return STYLE.contains(name);
    }
    static boolean safeValue(String name, String value) {
        if (value.length() > (name.equals("d") ? 200_000 : 32_000))
            return false;
        if (name.equals("class"))
            return value.length() <= 512 && value.matches("[-A-Za-z_0-9 \t\n\r]*");
        if (name.equals("id"))
            return ID.matcher(value).matches();
        if (name.equals("href"))
            return local(value);
        if (name.equals("fill") || name.equals("stroke") || name.equals("clip-path"))
            return value.matches("url\\(#[A-Za-z_][-A-Za-z_0-9.:]{0,127}\\)")
                    || value.matches("#[A-Fa-f0-9]{3,8}|[A-Za-z]{1,30}|rgba?\\([0-9.,% ]{1,80}\\)");
        if (value.toLowerCase(Locale.ROOT).contains("url") || value.contains(":") || value.contains("&")
                || value.contains("\\") || value.contains("@") || value.contains("<"))
            return false;
        if (name.equals("d") && !value.matches("[MmZzLlHhVvCcSsQqTtAa0-9eE+., \\t\\n\\r-]*"))
            return false;
        if (name.equals("transform") || name.equals("gradientTransform"))
            if (value.length() > 2_048 || !value.matches(
                        "\\s*(?:(?:matrix|translate|scale|rotate|skewX|skewY)\\([0-9eE+., \\t\\n\\r-]+\\)\\s*)*"))
                return false;
        numbers(value);
        return value.matches("[-A-Za-z0-9_#%.,+() '\"\\t\\n\\r]*");
    }
    private static final class Builder extends DefaultHandler {
        final Document document;
        Element root;
        final Deque<Element> stack = new ArrayDeque<>();
        final Map<String, Element> ids = new HashMap<>();
        int depth, blocked, nodes, text;
        boolean reduced;
        final long imageBudget;
        long imagePixels, imageSourcePixels, imageCharacters, imageWork;
        int imageCount;
        final Map<Element, Long> embeddedPixels = new IdentityHashMap<>();
        Builder(long imageBudget) throws Exception {
            this.imageBudget = imageBudget;
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        }
        @Override
        public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
            throw new SAXException("External SVG resources disabled");
        }
        @Override
        public void error(SAXParseException e) throws SAXException {
            throw e;
        }
        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            throw e;
        }
        @Override
        public void processingInstruction(String target, String data) {
            reduced = true;
        }
        @Override
        public void startElement(String uri, String local, String q, Attributes attrs) throws SAXException {
            if (Thread.currentThread().isInterrupted()) throw new SAXException("Preview cancelled");
            if (++nodes > 5_000 || ++depth > 64 || attrs.getLength() > 64)
                throw new SAXException("SVG structure limit");
            if (blocked > 0) {
                blocked++;
                return;
            }
            if (!stack.isEmpty() && stack.peek().getLocalName().equals("style")) {
                blocked = 1;
                reduced = true;
                return;
            }
            if (!TAGS.contains(local) || (!uri.isEmpty() && !uri.equals(NS))) {
                blocked = 1;
                reduced = true;
                return;
            }
            if (root == null && !local.equals("svg"))
                throw new SAXException("Expected SVG root");
            Element element = document.createElementNS(NS, local);
            if (root == null) {
                root = element;
                root.setAttribute("xmlns", NS);
                document.appendChild(root);
            } else
                stack.peek().appendChild(element);
            stack.push(element);
            for (int i = 0; i < attrs.getLength(); i++) {
                String name = attrs.getLocalName(i), value = attrs.getValue(i).trim(), namespace = attrs.getURI(i);
                if (!namespace.isEmpty() && !(namespace.equals(XLINK) && name.equals("href"))) {
                    reduced = true;
                    continue;
                }
                if (element.getLocalName().equals("style") && (name.equals("type") || name.equals("media"))) {
                    element.setAttribute(name, value);
                    continue;
                }
                if (name.equals("style")) {
                    element.setAttribute(name, value);
                    continue;
                }
                if (local.equals("image") && name.equals("href")) {
                    if (!value.regionMatches(true, 0, "data:image/png;base64,", 0, 22)
                            && !value.regionMatches(true, 0, "data:image/jpeg;base64,", 0, 23)) {
                        reduced = true;
                        continue;
                    }
                    if (element.hasAttributeNS(XLINK, "href")) throw new SAXException("Multiple SVG image sources");
                    try {
                        if (++imageCount > 16) throw new IllegalArgumentException("SVG image count limit");
                        var embedded = NotebookOutputImage.embedded(value, imageBudget - imagePixels,
                                64_000_000 - imageSourcePixels);
                        imagePixels += embedded.pixels(); imageSourcePixels += embedded.sourcePixels();
                        imageCharacters += embedded.uri().length();
                        if (imageCharacters > MAX_INPUT) throw new IllegalArgumentException("SVG image data limit");
                        element.setAttributeNS(XLINK, "xlink:href", embedded.uri());
                        root.setAttribute("xmlns:xlink", XLINK);
                        embeddedPixels.put(element, embedded.pixels());
                    } catch (Exception invalid) {
                        throw new SAXException("SVG embedded image unavailable or exceeds its budget", invalid);
                    }
                    continue;
                }
                if ((ATTRS.contains(name) || STYLE.contains(name)) && safeValue(name, value)) {
                    if (name.equals("id") && ids.put(value, element) != null)
                        throw new SAXException("Duplicate SVG id");
                    if (name.equals("href")) {
                        element.setAttributeNS(XLINK, "xlink:href", value);
                        root.setAttribute("xmlns:xlink", XLINK);
                    } else
                        element.setAttribute(name, value);
                } else
                    reduced = true;
            }
        }
        @Override
        public void endElement(String uri, String local, String q) {
            depth--;
            if (blocked > 0)
                blocked--;
            else
                stack.pop();
        }
        @Override
        public void characters(char[] c, int start, int length) throws SAXException {
            if ((text += length) > 100_000)
                throw new SAXException("SVG text limit");
            if (blocked == 0 && !stack.isEmpty())
                stack.peek().appendChild(document.createTextNode(new String(c, start, length)));
        }
        void validateGraph(Element element, Set<Element> active, int[] visits, int depth) {
            if (++visits[0] > 20_000 || depth > 64 || !active.add(element))
                throw new IllegalArgumentException("SVG reference expansion limit");
            imageWork += embeddedPixels.getOrDefault(element, 0L);
            if (imageWork > 4_000_000) throw new IllegalArgumentException("SVG image reference pixel limit");
            for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling())
                if (child instanceof Element e)
                    validateGraph(e, active, visits, depth + 1);
            NamedNodeMap attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String value = attr.getNodeValue();
                String id = value.startsWith("url(#") ? value.substring(5, value.length() - 1)
                        : attr.getLocalName() != null && attr.getLocalName().equals("href") && local(value)
                        ? value.substring(1)
                        : null;
                if (id != null && ids.containsKey(id))
                    validateGraph(ids.get(id), active, visits, depth + 1);
            }
            active.remove(element);
        }
    }
}
