// 스토어 그림을 앱 아이콘과 같은 벡터에서 뽑는다. JDK(17 이상)만 있으면 되고 의존성·글꼴·외부 그림이 없다.
//
//   java -Dfile.encoding=UTF-8 scripts/StoreGraphics.java <내보낼 폴더>   (레포 루트에서 실행. -D 는 JDK 17 에서 알림 글이 깨지지 않게 한다)
//
// 읽는 것: app/src/main/res/drawable/ic_launcher_foreground.xml, app/src/main/res/values/ic_launcher_background.xml
// 만드는 것: store-icon-512.png (512x512, 32비트 RGBA), store-feature-1024x500.png (1024x500, 24비트 RGB)
// 내보낸 그림은 레포에 커밋하지 않는다.
//
// 벡터는 <path> 의 fillColor·fillType·pathData(M L H V C Q Z)만 읽는다. 그 밖의 것(선, 그룹, 원호)을 쓰면
// 앱과 다른 그림이 조용히 나오지 않도록 멈춘다.

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class StoreGraphics {

    static final String FOREGROUND = "app/src/main/res/drawable/ic_launcher_foreground.xml";
    static final String BACKGROUND = "app/src/main/res/values/ic_launcher_background.xml";

    /** adaptive icon 108 좌표 가운데 화면에 보이는 72x72 (18..90). 스토어 아이콘은 이 부분을 꽉 채운다. */
    static final double VISIBLE_FROM = 18, VISIBLE_SIZE = 72;

    record Layer(Path2D.Double path, Color color) {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("사용법: java -Dfile.encoding=UTF-8 scripts/StoreGraphics.java <내보낼 폴더>");
            System.exit(2);
        }
        System.setProperty("java.awt.headless", "true");
        File out = new File(args[0]);
        if (!out.isDirectory() && !out.mkdirs()) throw new IOException("폴더를 만들 수 없다: " + out);
        List<Layer> mark = readVector(new File(FOREGROUND));
        Color background = readColor(new File(BACKGROUND), "ic_launcher_background");
        write(storeIcon(mark, background), new File(out, "store-icon-512.png"), 1024 * 1024);
        write(featureGraphic(mark, background), new File(out, "store-feature-1024x500.png"), 15 * 1024 * 1024);
    }

    static BufferedImage storeIcon(List<Layer> mark, Color background) {
        BufferedImage image = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = graphics(image);
        g.setColor(background);
        g.fillRect(0, 0, 512, 512);
        double scale = 512 / VISIBLE_SIZE;
        g.scale(scale, scale);
        g.translate(-VISIBLE_FROM, -VISIBLE_FROM);
        draw(g, mark);
        g.dispose();
        return image;
    }

    /** 왼쪽에 아이콘의 모양, 오른쪽에 이름. 이름은 글꼴을 쓰지 않고 선으로 그린다. */
    static BufferedImage featureGraphic(List<Layer> mark, Color background) {
        BufferedImage image = new BufferedImage(1024, 500, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = graphics(image);
        g.setColor(background);
        g.fillRect(0, 0, 1024, 500);

        // 모양의 실제 테두리를 재서 왼쪽 자리의 가운데에 놓는다(시안을 바꿔도 맞는다).
        java.awt.geom.Rectangle2D box = mark.get(0).path().getBounds2D();
        for (Layer layer : mark) box = box.createUnion(layer.path().getBounds2D());
        double scale = 330 / Math.max(box.getWidth(), box.getHeight());
        AffineTransform saved = g.getTransform();
        g.translate(272, 250);
        g.scale(scale, scale);
        g.translate(-box.getCenterX(), -box.getCenterY());
        draw(g, mark);
        g.setTransform(saved);

        g.setColor(mark.get(0).color());
        word(g, "\uC2EC\uD50C", 498, 112, 70, 15); // 심플
        word(g, "\uC190\uC790\uCDE8", 492, 222, 134, 24); // 손자취
        g.dispose();
        return image;
    }

    // ---- 이름 글자: 한 글자를 100x100 칸에 선(꺾은선)으로 그린다 ----

    static double[][] glyph(char c) {
        return switch (c) {
            case '\uC2EC' -> new double[][] {
                {31, 9, 29, 24, 9, 47}, {29, 24, 53, 47}, {80, 6, 80, 52},
                {19, 65, 81, 65, 81, 93, 19, 93, 19, 65}};
            case '\uD50C' -> new double[][] {
                {17, 8, 83, 8}, {37, 8, 37, 32}, {63, 8, 63, 32}, {13, 32, 87, 32}, {6, 48, 94, 48},
                {20, 62, 80, 62, 80, 78, 20, 78, 20, 94, 80, 94}};
            case '\uC190' -> new double[][] {
                {50, 5, 46, 17, 23, 32}, {48, 16, 77, 32}, {50, 40, 50, 56}, {8, 56, 92, 56},
                {21, 68, 21, 93, 83, 93}};
            case '\uC790' -> new double[][] {
                {9, 17, 61, 17}, {36, 17, 33, 42, 7, 80}, {33, 42, 63, 80},
                {79, 4, 79, 96}, {79, 47, 96, 47}};
            case '\uCDE8' -> new double[][] {
                {37, 3, 37, 12}, {12, 21, 62, 21}, {37, 21, 34, 32, 12, 46}, {35, 31, 63, 46},
                {6, 62, 69, 62}, {37, 62, 37, 93}, {87, 4, 87, 96}};
            default -> throw new IllegalArgumentException("그려 두지 않은 글자: " + c);
        };
    }

    static void word(Graphics2D g, String text, double x, double y, double size, double gap) {
        g.setStroke(new BasicStroke((float) (size * 0.096), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < text.length(); i++) {
            double left = x + i * (size + gap);
            for (double[] line : glyph(text.charAt(i))) {
                Path2D.Double path = new Path2D.Double();
                path.moveTo(left + line[0] * size / 100, y + line[1] * size / 100);
                for (int k = 2; k < line.length; k += 2) {
                    path.lineTo(left + line[k] * size / 100, y + line[k + 1] * size / 100);
                }
                g.draw(path);
            }
        }
    }

    // ---- 벡터 읽기 ----

    static List<Layer> readVector(File file) throws Exception {
        NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("*");
        List<Layer> layers = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            if (e.getTagName().equals("vector")) {
                if (!e.getAttribute("android:viewportWidth").equals("108")
                        || !e.getAttribute("android:viewportHeight").equals("108")) {
                    throw new IllegalStateException("viewport 는 108x108 이어야 한다: " + file);
                }
                continue;
            }
            if (!e.getTagName().equals("path") || e.hasAttribute("android:strokeColor") || e.hasAttribute("android:fillAlpha")) {
                throw new IllegalStateException("읽지 못하는 것이 있다(<" + e.getTagName() + ">, 선, 투명도): " + file);
            }
            boolean evenOdd = e.getAttribute("android:fillType").equals("evenOdd");
            Path2D.Double path = parsePath(e.getAttribute("android:pathData"));
            path.setWindingRule(evenOdd ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
            layers.add(new Layer(path, parseColor(e.getAttribute("android:fillColor"))));
        }
        if (layers.isEmpty()) throw new IllegalStateException("그릴 path 가 없다: " + file);
        return layers;
    }

    static Path2D.Double parsePath(String data) {
        Matcher m = Pattern.compile("[A-Za-z]|[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?").matcher(data);
        List<String> tokens = new ArrayList<>();
        while (m.find()) tokens.add(m.group());
        Path2D.Double path = new Path2D.Double();
        double x = 0, y = 0, startX = 0, startY = 0;
        char command = 0;
        int i = 0;
        while (i < tokens.size()) {
            if (Character.isLetter(tokens.get(i).charAt(0))) command = tokens.get(i++).charAt(0);
            char upper = Character.toUpperCase(command);
            if (upper == 'Z') {
                path.closePath();
                x = startX;
                y = startY;
                command = 0;
                continue;
            }
            int count = switch (upper) {
                case 'M', 'L' -> 2;
                case 'H', 'V' -> 1;
                case 'Q' -> 4;
                case 'C' -> 6;
                default -> throw new IllegalStateException("읽지 못하는 path 명령: " + command);
            };
            double[] v = new double[count];
            for (int k = 0; k < count; k++) v[k] = Double.parseDouble(tokens.get(i++));
            if (command != upper) { // 소문자는 지금 점에서의 거리
                for (int k = 0; k < count; k++) v[k] += upper == 'H' ? x : upper == 'V' ? y : k % 2 == 0 ? x : y;
            }
            switch (upper) {
                case 'M' -> {
                    path.moveTo(v[0], v[1]);
                    startX = v[0];
                    startY = v[1];
                    command = command == 'm' ? 'l' : 'L'; // M 뒤에 이어지는 좌표는 L
                }
                case 'L' -> path.lineTo(v[0], v[1]);
                case 'H' -> path.lineTo(v[0], y);
                case 'V' -> path.lineTo(x, v[0]);
                case 'Q' -> path.quadTo(v[0], v[1], v[2], v[3]);
                case 'C' -> path.curveTo(v[0], v[1], v[2], v[3], v[4], v[5]);
                default -> throw new AssertionError();
            }
            if (upper == 'H') x = v[0];
            else if (upper == 'V') y = v[0];
            else {
                x = v[count - 2];
                y = v[count - 1];
            }
        }
        return path;
    }

    static Color readColor(File file, String name) throws Exception {
        NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("color");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            if (e.getAttribute("name").equals(name)) return parseColor(e.getTextContent().trim());
        }
        throw new IllegalStateException("색이 없다: " + name);
    }

    static Color parseColor(String value) {
        if (!value.matches("#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})")) throw new IllegalStateException("색 값을 읽지 못한다: " + value);
        long bits = Long.parseLong(value.substring(1), 16);
        if (value.length() == 7) bits |= 0xFF000000L;
        return new Color((int) bits, true);
    }

    // ---- 그리기와 저장 ----

    static Graphics2D graphics(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    static void draw(Graphics2D g, List<Layer> layers) {
        for (Layer layer : layers) {
            g.setColor(layer.color());
            g.fill(layer.path());
        }
    }

    static void write(BufferedImage image, File file, long limit) throws IOException {
        if (!ImageIO.write(image, "png", file)) throw new IOException("PNG 를 쓰지 못했다: " + file);
        if (file.length() > limit) throw new IOException("크기 제한을 넘었다: " + file.length() + " > " + limit);
        System.out.println(file + " " + image.getWidth() + "x" + image.getHeight() + " " + file.length() + " bytes");
    }
}
