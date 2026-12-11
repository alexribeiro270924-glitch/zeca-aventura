# Zeca Aventura (versão Java) - v2

Jogo de plataforma em Java com Swing, agora com animações, partículas, cenário em camadas e sons gerados pelo próprio código. O Zeca, um robozinho, atravessa a fase pegando moedas, pulando em cima dos slimes roxos e chegando na bandeira.

## Controles

| Tecla | Ação |
|-------|------|
| ← → ou A D | Andar |
| ↑, W ou Espaço | Pular (segure mais tempo para pular mais alto) |
| M | Liga/desliga o som |
| R | Reiniciar |

## Como rodar

Você precisa do **JDK 11 ou mais novo** (por exemplo o [Temurin](https://adoptium.net)).

Direto, sem compilar:

```
java ZecaAventura.java
```

Ou compilando:

```
javac ZecaAventura.java
java ZecaAventura
```

## Novidades da v2

- Zeca animado: pernas e braços mexem ao andar, estica ao pular, achata ao pousar, pisca os olhos
- Partículas: poeira, brilho das moedas, explosão ao derrotar slimes, confete na vitória
- Cenário em camadas (sol, nuvens, montanhas e colinas se movem em velocidades diferentes), árvores, arbustos e flores
- Tela treme ao levar dano e o Zeca pisca ao renascer
- Sons criados por código (pulo, moeda, pisão, dano, vitória), sem arquivos de áudio
- Barra de progresso da fase e vidas em corações

## Como funciona

- O mapa da fase é desenhado com letras no começo do arquivo (`#` bloco, `o` moeda, `E` inimigo, `F` bandeira).
- Um `Timer` do Swing chama o jogo cerca de 60 vezes por segundo (laço do jogo).
- Gravidade e colisões são calculadas a cada quadro.
- Pular na cabeça do inimigo derrota ele; encostar de lado ou cair no buraco tira uma vida.

## O que aprendi

- Classes, objetos e interfaces em Java (`ActionListener`, `KeyListener`)
- Desenhar com `Graphics2D`
- Diferenças entre Python e Java para o mesmo programa
- Animação por transformações (`translate` e `scale`) e sistema de partículas
- Gerar sons com ondas (seno, quadrada e serra) usando `javax.sound.sampled`

## Próximos passos

- [ ] Criar uma segunda fase
- [ ] Separar o código em várias classes (Jogador, Inimigo, Fase)
- [ ] Salvar o recorde de pontos
