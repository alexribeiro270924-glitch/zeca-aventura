import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Zeca Aventura - jogo de plataforma em Java (Swing).
 * Versao 2: animacoes, particulas, cenario em camadas e sons gerados pelo codigo.
 * Nao precisa de nenhuma biblioteca extra nem de imagens, so o JDK.
 */
public class ZecaAventura extends JPanel implements ActionListener, KeyListener {

    static final int TAM = 40;                    // tamanho de cada bloco (pixels)
    static final int LARGURA = 800, ALTURA = 440; // tamanho da janela
    static final double GRAVIDADE = 0.7;
    static final double FORCA_PULO = -14.5;
    static final double VELOCIDADE = 4.5;

    // Mapa da fase. Cada caractere e um bloco:
    //   #  chao/bloco     o  moeda     E  inimigo     P  inicio     F  bandeira final
    static final String[] NIVEL = {
        "..........................................................................................",
        "..........................................................................................",
        "..........................................................................................",
        "..........................................................................................",
        "..........................................................................................",
        ".....................................o...........................o........................",
        "................................................................###.......................",
        "..............................oo....###.....................###.....................#.....",
        "..P.....ooo.....E...oo....E...............E.ooo...........E.........ooo.E...oo.....##..F..",
        "##############################..####################...#########################..########",
        "##############################..####################...#########################..########"
    };

    // ====================== SONS (gerados por codigo) ======================
    static class Som {
        static boolean ligado = true, disponivel = true;
        static final float TAXA = 22050f;
        static final Map<String, byte[]> cache = new HashMap<>();
        static final ExecutorService fila = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });

        // cada nota: {frequencia inicial, frequencia final, duracao (s), onda (0 seno, 1 quadrada, 2 serra), volume}
        static double[][] notas(String nome) {
            switch (nome) {
                case "pular":   return new double[][]{{350, 720, 0.14, 0, 0.35}};
                case "pouso":   return new double[][]{{140, 70, 0.07, 0, 0.30}};
                case "moeda":   return new double[][]{{988, 988, 0.06, 1, 0.16}, {1319, 1319, 0.16, 1, 0.16}};
                case "pisao":   return new double[][]{{500, 140, 0.12, 1, 0.22}};
                case "dano":    return new double[][]{{300, 90, 0.35, 2, 0.25}};
                case "vitoria": return new double[][]{{523, 523, 0.10, 1, 0.18}, {659, 659, 0.10, 1, 0.18},
                                                      {784, 784, 0.10, 1, 0.18}, {1047, 1047, 0.30, 1, 0.18}};
                default:        return new double[][]{{392, 392, 0.18, 1, 0.18}, {330, 330, 0.18, 1, 0.18},
                                                      {262, 262, 0.40, 1, 0.18}};
            }
        }

        static byte[] gerar(double[][] notas) {
            int total = 0;
            for (double[] n : notas) total += (int) (n[2] * TAXA);
            byte[] dados = new byte[total * 2];
            int pos = 0;
            for (double[] n : notas) {
                int amostras = (int) (n[2] * TAXA);
                double fase = 0;
                for (int i = 0; i < amostras; i++) {
                    double t = (double) i / amostras;
                    fase += 2 * Math.PI * (n[0] + (n[1] - n[0]) * t) / TAXA;
                    double v;
                    if (n[3] == 0) v = Math.sin(fase);
                    else if (n[3] == 1) v = Math.sin(fase) >= 0 ? 1 : -1;
                    else v = 2 * ((fase / (2 * Math.PI)) % 1.0) - 1;
                    double envelope = Math.min(1, Math.min(t * 20, (1 - t) * 6));
                    short s = (short) (v * envelope * n[4] * 32767);
                    dados[pos++] = (byte) (s & 0xff);
                    dados[pos++] = (byte) ((s >> 8) & 0xff);
                }
            }
            return dados;
        }

        static void tocar(String nome) {
            if (!ligado || !disponivel) return;
            final byte[] dados = cache.computeIfAbsent(nome, n -> gerar(notas(n)));
            fila.execute(() -> {
                try {
                    AudioFormat formato = new AudioFormat(TAXA, 16, 1, true, false);
                    Clip clip = AudioSystem.getClip();
                    clip.open(formato, dados, 0, dados.length);
                    clip.addLineListener(ev -> {
                        if (ev.getType() == LineEvent.Type.STOP) clip.close();
                    });
                    clip.start();
                } catch (Exception | Error e) {
                    disponivel = false;           // sem placa de som: o jogo segue sem audio
                }
            });
        }
    }

    // ====================== OBJETOS DO JOGO ======================
    /** Qualquer coisa que se mexe: o jogador e os inimigos. */
    static class Entidade {
        double x, y, vx, vy, anim;
        int w, h;
        boolean chao;
        int olha = 1;
    }

    static class Particula {
        double x, y, vx, vy, tam;
        int vida, vidaMax;
        Color cor;
        boolean gravidade, retangulo;
    }

    static class Texto {
        double x, y;
        int vida;
        String s;
        Color cor;
    }

    boolean[][] blocos, moedas;
    int[] deco;                                   // decoracao por coluna: 0 nada, 1 arvore, 2 arbusto, 3 flor
    List<Entidade> inimigos = new ArrayList<>();
    List<Particula> particulas = new ArrayList<>();
    List<Texto> textos = new ArrayList<>();
    int bandeiraC = -1, bandeiraR = -1;
    double inicioX, inicioY;
    int larguraMundo;

    Entidade jogador;
    double camera, squash;
    int vidas, pontos, moedasPegas, tempo, tremor, invencivel;
    String estado;                                // "jogando", "venceu" ou "perdeu"
    Set<Integer> teclas = new HashSet<>();
    Random rnd = new Random();

    public ZecaAventura() {
        setPreferredSize(new Dimension(LARGURA, ALTURA));
        setFocusable(true);
        addKeyListener(this);
        novoJogo();
        new Timer(16, this).start();              // ~60 quadros por segundo
    }

    // ---------- preparacao ----------
    void novoJogo() {
        vidas = 3;
        pontos = 0;
        moedasPegas = 0;
        tremor = 0;
        invencivel = 0;
        squash = 0;
        estado = "jogando";
        particulas.clear();
        textos.clear();
        carregarFase();
    }

    void carregarFase() {
        int linhas = NIVEL.length, colunas = NIVEL[0].length();
        blocos = new boolean[linhas][colunas];
        moedas = new boolean[linhas][colunas];
        inimigos.clear();
        bandeiraC = -1;
        bandeiraR = -1;
        for (int r = 0; r < linhas; r++) {
            for (int c = 0; c < colunas; c++) {
                char letra = NIVEL[r].charAt(c);
                if (letra == '#') blocos[r][c] = true;
                else if (letra == 'o') moedas[r][c] = true;
                else if (letra == 'E') inimigos.add(novoInimigo(c, r));
                else if (letra == 'F') { bandeiraC = c; bandeiraR = r; }
                else if (letra == 'P') { inicioX = c * TAM + 6; inicioY = r * TAM + TAM - 36; }
            }
        }
        larguraMundo = colunas * TAM;
        deco = new int[colunas];
        for (int c = 5; c < colunas - 3; c++) {
            boolean livre = true;
            for (int cc = c - 2; cc <= c + 2; cc++)
                for (int r = 6; r <= 8; r++)
                    if (ehBloco(cc, r)) livre = false;
            if (livre && ehBloco(c, 9) && Math.abs(c - bandeiraC) > 2) {
                int h = hash(c, 5) % 9;
                deco[c] = h == 0 ? 1 : (h == 3 ? 2 : (h == 6 ? 3 : 0));
            }
        }
        renascer();
    }

    void renascer() {
        jogador = new Entidade();
        jogador.x = inicioX;
        jogador.y = inicioY;
        jogador.w = 28;
        jogador.h = 36;
        camera = 0;
    }

    Entidade novoInimigo(int c, int r) {
        Entidade e = new Entidade();
        e.x = c * TAM + 4;
        e.y = r * TAM + TAM - 32;
        e.w = 32;
        e.h = 32;
        e.vx = -1.5;
        return e;
    }

    static int hash(int a, int b) {
        int v = a * 73856093 ^ b * 19349663;
        v ^= v >>> 13;
        return v & 0x7fffffff;
    }

    // ---------- teclado ----------
    boolean ehPulo(int tecla) {
        return tecla == KeyEvent.VK_SPACE || tecla == KeyEvent.VK_UP || tecla == KeyEvent.VK_W;
    }

    @Override
    public void keyPressed(KeyEvent ev) {
        int tecla = ev.getKeyCode();
        if (tecla == KeyEvent.VK_R) { novoJogo(); return; }
        if (tecla == KeyEvent.VK_M && !teclas.contains(tecla)) Som.ligado = !Som.ligado;
        if (ehPulo(tecla) && !teclas.contains(tecla) && estado.equals("jogando") && jogador.chao) {
            jogador.vy = FORCA_PULO;
            jogador.chao = false;
            squash = -0.22;                        // estica ao pular
            poeira(jogador.x + jogador.w / 2.0, jogador.y + jogador.h, 5);
            Som.tocar("pular");
        }
        teclas.add(tecla);
    }

    @Override
    public void keyReleased(KeyEvent ev) {
        int tecla = ev.getKeyCode();
        teclas.remove(tecla);
        if (ehPulo(tecla) && jogador.vy < -5) jogador.vy = -5;   // soltar cedo = pulo curto
    }

    @Override
    public void keyTyped(KeyEvent ev) { }

    // ---------- efeitos ----------
    void criarParticula(double x, double y, double vx, double vy, double tam, int vida,
                        Color cor, boolean gravidade, boolean retangulo) {
        Particula p = new Particula();
        p.x = x; p.y = y; p.vx = vx; p.vy = vy; p.tam = tam;
        p.vida = vida; p.vidaMax = vida; p.cor = cor;
        p.gravidade = gravidade; p.retangulo = retangulo;
        particulas.add(p);
    }

    void poeira(double x, double y, int n) {
        for (int i = 0; i < n; i++)
            criarParticula(x + (rnd.nextDouble() - 0.5) * 12, y, (rnd.nextDouble() - 0.5) * 3,
                    -rnd.nextDouble() * 1.2, 3 + rnd.nextDouble() * 4, 16 + rnd.nextInt(12),
                    new Color(235, 225, 200), false, false);
    }

    void faiscas(double x, double y, Color cor, int n, double vel) {
        for (int i = 0; i < n; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            double v = vel * (0.4 + rnd.nextDouble() * 0.6);
            criarParticula(x, y, Math.cos(ang) * v, Math.sin(ang) * v - 1, 2 + rnd.nextDouble() * 3,
                    22 + rnd.nextInt(14), cor, true, false);
        }
    }

    void confete() {
        Color[] cores = {new Color(0xff5252), new Color(0xffd740), new Color(0x69f0ae),
                         new Color(0x40c4ff), new Color(0xe040fb)};
        criarParticula(camera + rnd.nextDouble() * LARGURA, -10, (rnd.nextDouble() - 0.5) * 2,
                1 + rnd.nextDouble() * 2, 6 + rnd.nextDouble() * 4, 150,
                cores[rnd.nextInt(cores.length)], false, true);
    }

    void texto(double x, double y, String s, Color cor) {
        Texto t = new Texto();
        t.x = x; t.y = y; t.s = s; t.cor = cor; t.vida = 45;
        textos.add(t);
    }

    void atualizarEfeitos() {
        for (Particula p : particulas) {
            p.x += p.vx;
            p.y += p.vy;
            if (p.gravidade) p.vy += 0.25;
            else p.vx *= 0.96;
            p.vida--;
        }
        particulas.removeIf(p -> p.vida <= 0);
        for (Texto t : textos) { t.y -= 0.8; t.vida--; }
        textos.removeIf(t -> t.vida <= 0);
        if (tremor > 0) tremor--;
        if (invencivel > 0) invencivel--;
        squash *= 0.8;
    }

    // ---------- fisica ----------
    boolean ehBloco(int c, int r) {
        return r >= 0 && r < blocos.length && c >= 0 && c < blocos[0].length && blocos[r][c];
    }

    boolean bateBloco(double x, double y, int w, int h) {
        int c0 = (int) Math.floor(x / TAM), c1 = (int) Math.floor((x + w - 1) / TAM);
        int r0 = (int) Math.floor(y / TAM), r1 = (int) Math.floor((y + h - 1) / TAM);
        for (int c = c0; c <= c1; c++)
            for (int r = r0; r <= r1; r++)
                if (ehBloco(c, r)) return true;
        return false;
    }

    /** Move uma entidade e resolve as batidas. Devolve true se bateu de lado. */
    boolean mover(Entidade e) {
        boolean bateuLado = false;

        e.x += e.vx;
        if (bateBloco(e.x, e.y, e.w, e.h)) {
            bateuLado = true;
            if (e.vx > 0) e.x = Math.floor((e.x + e.w - 1) / TAM) * TAM - e.w;
            else if (e.vx < 0) e.x = (Math.floor(e.x / TAM) + 1) * TAM;
        }

        e.chao = false;
        e.y += e.vy;
        if (bateBloco(e.x, e.y, e.w, e.h)) {
            if (e.vy > 0) {
                e.y = Math.floor((e.y + e.h - 1) / TAM) * TAM - e.h;
                e.chao = true;
            } else if (e.vy < 0) {
                e.y = (Math.floor(e.y / TAM) + 1) * TAM;
            }
            e.vy = 0;
        }
        return bateuLado;
    }

    void atualizarJogador() {
        Entidade j = jogador;
        j.vx = 0;
        if (teclas.contains(KeyEvent.VK_LEFT) || teclas.contains(KeyEvent.VK_A)) { j.vx = -VELOCIDADE; j.olha = -1; }
        if (teclas.contains(KeyEvent.VK_RIGHT) || teclas.contains(KeyEvent.VK_D)) { j.vx = VELOCIDADE; j.olha = 1; }
        j.vy = Math.min(j.vy + GRAVIDADE, 15);
        boolean estavaNoChao = j.chao;
        double impacto = j.vy;
        mover(j);
        j.x = Math.max(0, Math.min(j.x, larguraMundo - j.w));

        if (!estavaNoChao && j.chao && impacto > 4) {   // acabou de pousar
            squash = 0.3;                                // achata ao pousar
            poeira(j.x + j.w / 2.0, j.y + j.h, 6);
            Som.tocar("pouso");
        }
        if (j.chao && j.vx != 0) {
            j.anim += 0.35;                              // animacao das pernas
            if (tempo % 8 == 0) poeira(j.x + j.w / 2.0 - j.olha * 8, j.y + j.h, 1);
        }
        if (j.y > ALTURA + 80) perderVida();             // caiu no buraco
    }

    void atualizarInimigos() {
        for (Entidade i : inimigos) {
            i.vy = Math.min(i.vy + GRAVIDADE, 15);
            if (mover(i)) i.vx = -i.vx;
            if (i.chao) {                                // nao cai de plataformas
                double frente = i.vx > 0 ? i.x + i.w + 2 : i.x - 2;
                int abaixo = (int) Math.floor((i.y + i.h + 2) / TAM);
                if (!ehBloco((int) Math.floor(frente / TAM), abaixo)) i.vx = -i.vx;
            }
        }
        inimigos.removeIf(i -> i.y > ALTURA + 100);
    }

    boolean sobrepoe(double x1, double y1, double w1, double h1, double x2, double y2, double w2, double h2) {
        return x1 < x2 + w2 && x1 + w1 > x2 && y1 < y2 + h2 && y1 + h1 > y2;
    }

    void verificarColisoes() {
        Entidade j = jogador;
        for (int r = 0; r < moedas.length; r++) {
            for (int c = 0; c < moedas[0].length; c++) {
                if (moedas[r][c] && sobrepoe(j.x, j.y, j.w, j.h, c * TAM + 10, r * TAM + 10, 20, 20)) {
                    moedas[r][c] = false;
                    moedasPegas++;
                    pontos += 10;
                    faiscas(c * TAM + 20, r * TAM + 20, new Color(0xffe066), 8, 3);
                    texto(c * TAM + 12, r * TAM, "+10", new Color(0xffe066));
                    Som.tocar("moeda");
                }
            }
        }

        for (Entidade i : new ArrayList<>(inimigos)) {
            if (sobrepoe(j.x, j.y, j.w, j.h, i.x, i.y, i.w, i.h)) {
                boolean veioDeCima = j.vy > 0 && (j.y + j.h - j.vy) <= i.y + 8;
                if (veioDeCima) {
                    inimigos.remove(i);
                    j.vy = -9;
                    pontos += 100;
                    faiscas(i.x + i.w / 2.0, i.y + i.h / 2.0, new Color(0xb36bd6), 16, 4);
                    texto(i.x, i.y - 10, "+100", Color.WHITE);
                    tremor = 5;
                    Som.tocar("pisao");
                } else if (invencivel == 0) {
                    perderVida();
                    return;
                }
            }
        }

        if (bandeiraC >= 0 && sobrepoe(j.x, j.y, j.w, j.h,
                bandeiraC * TAM + 14, (bandeiraR - 3) * TAM, 12, 4 * TAM)) {
            pontos += vidas * 100;
            estado = "venceu";
            Som.tocar("vitoria");
        }
    }

    void perderVida() {
        faiscas(jogador.x + jogador.w / 2.0, jogador.y + jogador.h / 2.0, new Color(0x4dd0c4), 22, 5);
        tremor = 18;
        vidas--;
        if (vidas <= 0) {
            estado = "perdeu";
            Som.tocar("fim");
        } else {
            Som.tocar("dano");
            renascer();
            invencivel = 100;
        }
    }

    void atualizarCamera() {
        double alvo = jogador.x - LARGURA / 3.0;
        double destino = Math.max(0, Math.min(alvo, larguraMundo - LARGURA));
        camera += (destino - camera) * 0.2;                // camera suave
    }

    // ---------- laco principal ----------
    @Override
    public void actionPerformed(ActionEvent ev) {
        tempo++;
        if (estado.equals("jogando")) {
            atualizarJogador();
            if (estado.equals("jogando")) {
                atualizarInimigos();
                verificarColisoes();
            }
            atualizarCamera();
        } else if (estado.equals("venceu") && tempo % 2 == 0) {
            confete();
        }
        atualizarEfeitos();
        repaint();
    }

    // ====================== DESENHO ======================
    @Override
    protected void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = (Graphics2D) g0;
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int cam = (int) camera;

        int tx = 0, ty = 0;
        if (tremor > 0) {
            int a = Math.min(6, tremor / 2 + 1);
            tx = rnd.nextInt(2 * a + 1) - a;
            ty = rnd.nextInt(2 * a + 1) - a;
        }

        desenharFundo(g, cam);
        g.translate(tx, ty);
        desenharDecoracao(g, cam);
        desenharBlocos(g, cam);
        desenharBandeira(g, cam);
        desenharInimigos(g, cam);
        desenharJogador(g, cam);
        desenharParticulas(g, cam);
        g.translate(-tx, -ty);
        desenharHud(g);

        if (estado.equals("venceu")) mensagem(g, "VOCE VENCEU!", "Aperte R para jogar de novo");
        else if (estado.equals("perdeu")) mensagem(g, "GAME OVER", "Aperte R para tentar de novo");
    }

    void nuvem(Graphics2D g, double x, double y, double escala, int alfa) {
        g.setColor(new Color(255, 255, 255, alfa));
        g.fillOval((int) x, (int) y, (int) (90 * escala), (int) (30 * escala));
        g.fillOval((int) (x + 18 * escala), (int) (y - 14 * escala), (int) (50 * escala), (int) (34 * escala));
        g.fillOval((int) (x + 44 * escala), (int) (y - 8 * escala), (int) (40 * escala), (int) (28 * escala));
    }

    void desenharFundo(Graphics2D g, int cam) {
        g.setPaint(new GradientPaint(0, 0, new Color(0x3d9bff), 0, ALTURA, new Color(0xcdeeff)));
        g.fillRect(0, 0, LARGURA, ALTURA);

        // sol com brilho
        for (int k = 4; k >= 1; k--) {
            g.setColor(new Color(255, 240, 150, 28));
            g.fillOval(660 - 34 - k * 14, 70 - 34 - k * 14, 68 + k * 28, 68 + k * 28);
        }
        g.setColor(new Color(0xfff3a0));
        g.fillOval(626, 36, 68, 68);

        // nuvens distantes e proximas
        for (int k = 0; k < 6; k++) {
            double x = mod(k * 260 - cam * 0.12, LARGURA + 260) - 130;
            nuvem(g, x, 30 + (k * 37) % 70, 0.7, 170);
        }
        for (int k = 0; k < 4; k++) {
            double x = mod(k * 330 + 90 - cam * 0.3, LARGURA + 330) - 160;
            nuvem(g, x, 70 + (k * 53) % 60, 1.0, 235);
        }

        // montanhas
        int[] alturas = {110, 160, 90, 140, 120, 170, 100};
        int largMont = 220;
        int inicio = (int) Math.floor(cam * 0.25 / largMont) - 1;
        for (int i = inicio; i <= inicio + LARGURA / largMont + 3; i++) {
            double bx = i * largMont - cam * 0.25;
            int h = alturas[Math.floorMod(i, alturas.length)];
            int[] xs = {(int) bx, (int) (bx + largMont / 2.0), (int) (bx + largMont)};
            int[] ys = {360, 360 - h, 360};
            g.setColor(new Color(0x9db9d9));
            g.fillPolygon(xs, ys, 3);
            if (h > 130) {
                g.setColor(new Color(0xf2f7fc));
                int topo = 360 - h;
                g.fillPolygon(new int[]{xs[1] - 18, xs[1], xs[1] + 18}, new int[]{topo + 30, topo, topo + 30}, 3);
            }
        }

        // colinas em duas camadas
        colina(g, cam * 0.5, 345, 28, 14, new Color(0x7bc96f));
        colina(g, cam * 0.75, 362, 20, 9, new Color(0x5fb35a));
    }

    void colina(Graphics2D g, double deslocamento, double base, double a1, double a2, Color cor) {
        int pontos = LARGURA / 16 + 2;
        int[] xs = new int[pontos + 2], ys = new int[pontos + 2];
        for (int i = 0; i < pontos; i++) {
            double x = i * 16;
            xs[i] = (int) x;
            ys[i] = (int) (base - (a1 * Math.sin((x + deslocamento) / 90.0) + a2 * Math.sin((x + deslocamento) / 37.0)));
        }
        xs[pontos] = LARGURA + 16;
        ys[pontos] = ALTURA;
        xs[pontos + 1] = 0;
        ys[pontos + 1] = ALTURA;
        g.setColor(cor);
        g.fillPolygon(xs, ys, pontos + 2);
    }

    static double mod(double a, double b) {
        return ((a % b) + b) % b;
    }

    void desenharDecoracao(Graphics2D g, int cam) {
        int primeira = Math.max(0, cam / TAM - 1), ultima = Math.min(deco.length - 1, (cam + LARGURA) / TAM + 1);
        for (int c = primeira; c <= ultima; c++) {
            int x = c * TAM - cam + TAM / 2, chaoY = 9 * TAM;
            if (deco[c] == 1) {                                   // arvore
                g.setColor(new Color(0x6d4c2f));
                g.fillRect(x - 4, chaoY - 34, 8, 36);
                g.setColor(new Color(0x2e8b3a));
                g.fillOval(x - 24, chaoY - 72, 48, 44);
                g.setColor(new Color(0x3fa84b));
                g.fillOval(x - 18, chaoY - 80, 36, 34);
                g.setColor(new Color(0x56c25f));
                g.fillOval(x - 10, chaoY - 74, 14, 10);
            } else if (deco[c] == 2) {                            // arbusto
                g.setColor(new Color(0x2e8b3a));
                g.fillOval(x - 22, chaoY - 20, 28, 24);
                g.fillOval(x - 4, chaoY - 24, 30, 28);
                g.setColor(new Color(0x3fa84b));
                g.fillOval(x - 12, chaoY - 26, 26, 26);
            } else if (deco[c] == 3) {                            // flores
                for (int k = -1; k <= 1; k++) {
                    int fx = x + k * 9;
                    g.setColor(new Color(0x2e8b3a));
                    g.drawLine(fx, chaoY, fx, chaoY - 12 - (k + 1) * 2);
                    g.setColor(k == 0 ? new Color(0xffeb3b) : new Color(0xff6f91));
                    g.fillOval(fx - 4, chaoY - 18 - (k + 1) * 2, 8, 8);
                    g.setColor(new Color(0xfff8e1));
                    g.fillOval(fx - 1, chaoY - 15 - (k + 1) * 2, 3, 3);
                }
            }
        }
    }

    void desenharBlocos(Graphics2D g, int cam) {
        int primeira = Math.max(0, cam / TAM), ultima = Math.min(blocos[0].length - 1, (cam + LARGURA) / TAM + 1);
        for (int c = primeira; c <= ultima; c++) {
            for (int r = 0; r < NIVEL.length; r++) {
                int x = c * TAM - cam, y = r * TAM;
                if (blocos[r][c]) {
                    boolean tijolo = r < 9;                       // blocos flutuantes viram tijolos
                    g.setColor(tijolo ? new Color(0xc8773a) : (r >= 10 ? new Color(0x7a4e24) : new Color(0x8b5a2b)));
                    g.fillRect(x, y, TAM, TAM);
                    g.setColor(new Color(0, 0, 0, 55));
                    if (tijolo) {
                        g.drawLine(x, y + 13, x + TAM, y + 13);
                        g.drawLine(x, y + 26, x + TAM, y + 26);
                        g.drawLine(x + 20, y, x + 20, y + 13);
                        g.drawLine(x + 10, y + 13, x + 10, y + 26);
                        g.drawLine(x + 30, y + 13, x + 30, y + 26);
                        g.drawLine(x + 20, y + 26, x + 20, y + TAM);
                        g.setColor(new Color(255, 255, 255, 45));
                        g.drawLine(x, y + 1, x + TAM, y + 1);
                    } else {
                        for (int k = 0; k < 4; k++) {                // pedrinhas na terra
                            int h = hash(c * 7 + k, r);
                            g.fillOval(x + 4 + h % 30, y + 14 + (h / 31) % 22, 4, 3);
                        }
                    }
                    g.setColor(new Color(0, 0, 0, 40));
                    g.drawRect(x, y, TAM - 1, TAM - 1);
                    if (!ehBloco(c, r - 1)) {                        // grama
                        g.setColor(new Color(0x4fc24f));
                        g.fillRect(x, y, TAM, 10);
                        g.setColor(new Color(0x7be07b));
                        g.fillRect(x, y, TAM, 3);
                        g.setColor(new Color(0x4fc24f));
                        for (int k = 0; k < 5; k++) {
                            int bx = x + 3 + k * 8 + hash(c, k) % 3;
                            g.fillPolygon(new int[]{bx, bx + 3, bx + 6}, new int[]{y, y - 4, y}, 3);
                        }
                        g.setColor(new Color(0x2e9a33));
                        g.fillRect(x, y + 8, TAM, 2);
                    }
                } else if (moedas[r][c]) {
                    double giro = Math.abs(Math.cos(tempo / 9.0 + c * 0.7));
                    int largura = (int) Math.max(4, 18 * giro);
                    int cx = x + TAM / 2, cy = y + TAM / 2 + (int) (Math.sin(tempo / 10.0 + c) * 3);
                    g.setColor(new Color(255, 230, 100, 55));
                    g.fillOval(cx - 15, cy - 15, 30, 30);
                    g.setColor(new Color(0xffc107));
                    g.fillOval(cx - largura / 2, cy - 12, largura, 24);
                    g.setColor(new Color(0xffe066));
                    g.fillOval(cx - largura / 2 + 2, cy - 9, Math.max(2, largura - 6), 18);
                    g.setColor(new Color(0xc99700));
                    g.drawOval(cx - largura / 2, cy - 12, largura, 24);
                    g.setColor(new Color(255, 255, 255, 200));
                    g.fillOval(cx - largura / 4, cy - 8, Math.max(2, largura / 4), 5);
                }
            }
        }
    }

    void desenharBandeira(Graphics2D g, int cam) {
        if (bandeiraC < 0) return;
        int x = bandeiraC * TAM + 18 - cam;
        int topo = (bandeiraR - 3) * TAM, base = (bandeiraR + 1) * TAM;
        g.setColor(new Color(0xcfd8dc));
        g.fillRect(x - 2, topo, 4, base - topo);
        g.setColor(new Color(0xffc107));
        g.fillOval(x - 6, topo - 8, 12, 12);
        int partes = 8;
        int[] xs = new int[partes * 2], ys = new int[partes * 2];
        for (int i = 0; i < partes; i++) {
            double onda = Math.sin(tempo / 6.0 + i * 0.7) * 3 * (i / (double) partes + 0.3);
            xs[i] = x + 2 + i * 5;
            ys[i] = (int) (topo + 2 + onda);
            xs[partes * 2 - 1 - i] = x + 2 + i * 5;
            ys[partes * 2 - 1 - i] = (int) (topo + 26 + onda);
        }
        g.setColor(new Color(0xe53935));
        g.fillPolygon(xs, ys, partes * 2);
        g.setColor(new Color(0xffffff));
        g.fillOval(x + 10, topo + 9, 8, 8);
    }

    void desenharInimigos(Graphics2D g, int cam) {
        AffineTransform antigo = g.getTransform();
        for (Entidade i : inimigos) {
            double ox = i.x - cam + i.w / 2.0, oy = i.y + i.h;
            if (ox < -60 || ox > LARGURA + 60) continue;
            double onda = Math.sin(tempo / 5.0 + i.x / 25.0);
            g.translate(ox, oy);
            g.scale(1 + 0.07 * onda, 1 - 0.09 * onda);
            g.setColor(new Color(0x5b2c6f));
            g.fillArc(-18, -34, 36, 68, 0, 180);
            g.setColor(new Color(0x9b59b6));
            g.fillArc(-16, -32, 32, 64, 0, 180);
            g.setColor(new Color(255, 255, 255, 90));
            g.fillOval(-11, -27, 9, 5);
            g.setColor(Color.WHITE);
            g.fillOval(-10, -21, 9, 10);
            g.fillOval(1, -21, 9, 10);
            int olhar = i.vx > 0 ? 2 : -2;
            g.setColor(Color.BLACK);
            g.fillOval(-7 + olhar, -18, 4, 5);
            g.fillOval(4 + olhar, -18, 4, 5);
            g.setStroke(new BasicStroke(2));
            g.drawLine(-11, -24, -3, -21);
            g.drawLine(11, -24, 3, -21);
            g.setStroke(new BasicStroke(1));
            g.setTransform(antigo);
        }
    }

    void desenharJogador(Graphics2D g, int cam) {
        Entidade j = jogador;
        if (invencivel > 0 && (tempo / 4) % 2 == 0) return;     // pisca ao renascer
        AffineTransform antigo = g.getTransform();
        g.translate(j.x - cam + j.w / 2.0, j.y + j.h);
        g.scale(1 + squash, 1 - squash);                         // estica e achata
        g.scale(j.olha, 1);                                      // vira para onde anda

        boolean ar = !j.chao;
        double passo = Math.sin(j.anim);
        double pernaE = ar ? -4 : -Math.max(0, passo) * 4;
        double pernaD = ar ? -4 : -Math.max(0, -passo) * 4;
        double braco = ar ? -3 : passo * 3;

        g.setColor(new Color(0x37474f));                         // pernas
        g.fillRoundRect(-11, (int) (-8 + pernaE), 9, 8, 3, 3);
        g.fillRoundRect(2, (int) (-8 + pernaD), 9, 8, 3, 3);

        g.setPaint(new GradientPaint(0, -36, new Color(0x4fe0cf), 0, -8, new Color(0x1a8f84)));
        g.fillRoundRect(-14, -36, 28, 28, 10, 10);               // corpo
        g.setColor(new Color(0x00695c));
        g.drawRoundRect(-14, -36, 28, 28, 10, 10);

        g.setColor(new Color(0x12222b));                         // visor
        g.fillRoundRect(-10, -32, 20, 14, 6, 6);
        boolean piscando = tempo % 130 < 6;
        int alturaOlho = piscando ? 1 : 6;
        g.setColor(new Color(0xb6ffff));
        g.fillRoundRect(-3, -25 - alturaOlho / 2, 4, alturaOlho, 2, 2);
        g.fillRoundRect(4, -25 - alturaOlho / 2, 4, alturaOlho, 2, 2);

        int brilho = 150 + (int) (Math.sin(tempo / 8.0) * 90);   // luzinha do peito
        g.setColor(new Color(255, Math.min(255, brilho), 60));
        g.fillOval(-3, -16, 6, 6);

        g.setColor(new Color(0x26a69a));                         // bracos
        g.fillRoundRect(-18, (int) (-30 + braco), 4, 13, 3, 3);
        g.fillRoundRect(14, (int) (-30 - braco), 4, 13, 3, 3);

        double balanco = Math.max(-5, Math.min(5, -j.vx * 0.8)) + Math.sin(tempo / 9.0) * 1.5;
        g.setColor(new Color(0x555555));                         // antena
        g.setStroke(new BasicStroke(2));
        g.drawLine(0, -36, (int) balanco, -43);
        g.setStroke(new BasicStroke(1));
        g.setColor(new Color(0xff5252));
        g.fillOval((int) (balanco - 3.5), -47, 7, 7);

        g.setTransform(antigo);
    }

    void desenharParticulas(Graphics2D g, int cam) {
        for (Particula p : particulas) {
            float a = Math.max(0f, Math.min(1f, p.vida / (float) p.vidaMax));
            g.setColor(new Color(p.cor.getRed(), p.cor.getGreen(), p.cor.getBlue(), (int) (255 * a)));
            if (p.retangulo) {
                g.fillRect((int) (p.x - cam), (int) p.y, (int) p.tam, (int) (p.tam * 0.6));
            } else {
                int s = (int) Math.max(1, p.tam * (0.4 + 0.6 * a));
                g.fillOval((int) (p.x - cam), (int) p.y, s, s);
            }
        }
        g.setFont(new Font("Arial", Font.BOLD, 16));
        for (Texto t : textos) {
            int alfa = Math.min(255, t.vida * 8);
            g.setColor(new Color(0, 0, 0, alfa / 2));
            g.drawString(t.s, (int) (t.x - cam) + 1, (int) t.y + 1);
            g.setColor(new Color(t.cor.getRed(), t.cor.getGreen(), t.cor.getBlue(), alfa));
            g.drawString(t.s, (int) (t.x - cam), (int) t.y);
        }
    }

    void coracao(Graphics2D g, int x, int y, int s, Color cor) {
        g.setColor(cor);
        g.fillOval(x, y, s / 2 + 1, s / 2 + 1);
        g.fillOval(x + s / 2 - 1, y, s / 2 + 1, s / 2 + 1);
        g.fillPolygon(new int[]{x, x + s, x + s / 2}, new int[]{y + s / 4 + 1, y + s / 4 + 1, y + s}, 3);
    }

    void desenharHud(Graphics2D g) {
        g.setColor(new Color(0, 0, 0, 100));
        g.fillRoundRect(10, 8, 330, 34, 16, 16);
        for (int i = 0; i < 3; i++)
            coracao(g, 22 + i * 24, 16, 18, i < vidas ? new Color(0xff5252) : new Color(255, 255, 255, 60));
        g.setColor(new Color(0xffc107));
        g.fillOval(100, 16, 18, 18);
        g.setColor(new Color(0xffe066));
        g.fillOval(104, 19, 10, 12);
        g.setColor(Color.WHITE);
        g.setFont(new Font("Arial", Font.BOLD, 15));
        g.drawString("x " + moedasPegas, 124, 30);
        g.drawString("Pontos: " + pontos, 190, 30);

        int bx = LARGURA - 190, by = 20, bl = 170;                // progresso da fase
        g.setColor(new Color(0, 0, 0, 100));
        g.fillRoundRect(bx - 6, by - 8, bl + 12, 22, 12, 12);
        g.setColor(new Color(255, 255, 255, 90));
        g.fillRoundRect(bx, by, bl, 6, 6, 6);
        double prog = Math.max(0, Math.min(1, jogador.x / (larguraMundo - 100.0)));
        g.setColor(new Color(0x4fe0cf));
        g.fillOval(bx + (int) (prog * bl) - 6, by - 3, 12, 12);

        if (tempo < 420) {                                        // dica inicial
            int alfa = (int) Math.min(255, (420 - tempo) * 3);
            String dica = "Setas ou A/D: andar   Espaco: pular   M: som   R: reiniciar";
            g.setFont(new Font("Arial", Font.BOLD, 14));
            g.setColor(new Color(0, 0, 0, alfa / 2));
            g.drawString(dica, centralizar(g, dica) + 1, ALTURA - 19);
            g.setColor(new Color(255, 255, 255, alfa));
            g.drawString(dica, centralizar(g, dica), ALTURA - 20);
        }
    }

    void mensagem(Graphics2D g, String titulo, String subtitulo) {
        g.setColor(new Color(0x1b2a41, false));
        g.setColor(new Color(27, 42, 65, 225));
        g.fillRoundRect(150, 125, LARGURA - 300, 190, 24, 24);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(3));
        g.drawRoundRect(150, 125, LARGURA - 300, 190, 24, 24);
        g.setStroke(new BasicStroke(1));
        g.setFont(new Font("Arial", Font.BOLD, 34));
        g.drawString(titulo, centralizar(g, titulo), 185);
        g.setFont(new Font("Arial", Font.PLAIN, 16));
        String placar = "Moedas: " + moedasPegas + "     Pontos: " + pontos;
        g.drawString(placar, centralizar(g, placar), 230);
        g.setColor(new Color(0xcfd8dc));
        g.setFont(new Font("Arial", Font.PLAIN, 14));
        g.drawString(subtitulo, centralizar(g, subtitulo), 285);
    }

    int centralizar(Graphics2D g, String texto) {
        return (LARGURA - g.getFontMetrics().stringWidth(texto)) / 2;
    }

    // ---------- inicio do programa ----------
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame janela = new JFrame("Zeca Aventura");
            ZecaAventura jogo = new ZecaAventura();
            janela.add(jogo);
            janela.pack();
            janela.setResizable(false);
            janela.setLocationRelativeTo(null);
            janela.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            janela.setVisible(true);
            jogo.requestFocusInWindow();
        });
    }
}
