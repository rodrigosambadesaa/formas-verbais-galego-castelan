# Benchmark de alineamiento ES-GL

## Resultado

Se ejecutaron cinco iteraciones por implementación, descartando una iteración
de calentamiento. La entrada fue la misma para ambas: `tmp-inline-smoke/con_vbal.txt`,
con 2.809 pares originales y 2.650 pares después del filtrado de conflictos.
Cada variante se ejecutó en un proceso independiente.

| Implementación | Tiempo mediano | CPU mediana (usuario + sistema) | Pico de memoria | Filas generadas |
|---|---:|---:|---:|---:|
| Lógica original del Colab | 6,524 s | 6,515 s | 379,87 MiB | 248.741 |
| `corpus_verbal.py` | **6,065 s** | **6,105 s** | 400,57 MiB | 332.215 |

En esta prueba, `corpus_verbal.py` fue aproximadamente un 7,0 % más rápido y
consumió un 6,3 % menos de tiempo de CPU. La lógica original consumió, en
cambio, unos 20,7 MiB menos de memoria, aproximadamente un 5,4 % menos.

## Interpretación

- **Tiempo de ejecución:** ventaja de `corpus_verbal.py`.
- **CPU:** ventaja de `corpus_verbal.py`.
- **Memoria máxima:** ventaja de la lógica original del Colab.
- **Volumen de salida:** `corpus_verbal.py` produjo un 33,6 % más de filas en
  este lote. Por tanto, su ventaja de tiempo no debe interpretarse como que
  realiza exactamente el mismo trabajo: las dos implementaciones tienen
  reglas diferentes para personas, tiempos compuestos, formas nominales y
  deduplicación.

La conclusión técnica equilibrada es que `corpus_verbal.py` es más eficiente en
tiempo y CPU en esta carga, pero no es la implementación de menor consumo de
memoria. Además, la eficiencia no sustituye a la validación lingüística: el
benchmark mide recursos y rendimiento, no cuál corpus es más correcto.

## Alcance y limitación importante

El archivo original de Colab no es un programa Python ejecutable directamente:
contiene comandos de notebook como `!rm`, `!sort` y `!cpan`, además de depender
del estado interactivo de Colab. Por esa razón no sería honesto presentar una
ejecución directa del `.py` original como comparación reproducible.

El benchmark compara la lógica original de alineamiento, encapsulada en
`copia_de_corpus_verbais_aliñados_adaptado.py`, con `corpus_verbal.py`, usando
las mismas salidas de conjugación de LinguaKit. Así se aísla la parte común y
se evita que la instalación o la latencia externa de LinguaKit dominen la
medición. El script reproducible es `benchmark_formas_verbais.py`.

## Reproducir

Desde la raíz del repositorio:

```bash
python3 benchmark_formas_verbais.py --iterations 5
```

El script mide tiempo de pared, tiempo de CPU (`ru_utime + ru_stime`) y pico de
memoria (`ru_maxrss`). Para evitar que una ejecución contamine la siguiente,
cada variante se lanza en procesos separados.

