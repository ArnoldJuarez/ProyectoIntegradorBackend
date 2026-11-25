# Monitor de Ssiomama (Selenium)

Monitorización **sintética**: un Chrome controlado por Selenium recorre la web y el panel como lo haría una persona, mide cuánto tarda cada pantalla en mostrar su contenido y apunta qué falló. No forma parte del backend ni se despliega con él: lo mira desde fuera, así que sigue funcionando aunque el servidor se caiga, y es justo entonces cuando avisa.

## Qué comprueba en cada ronda

| # | Comprobación | Cómo | Falla si… |
|---|---|---|---|
| 1 | La API pública responde | `GET /api/publico/agenda` por HTTP | no contesta 200 |
| 2 | La API privada rechaza sin sesión | `GET /api/pedidos` sin cookie | contesta algo distinto de **401** (alguien abrió datos de clientes) |
| 3 | La portada carga | Selenium abre `/` y espera el `h1` | no aparece en 15 s |
| 4 | La agenda muestra las noches | `/agenda`, espera las filas o el aviso «No hay fechas» | se queda en «Cargando…» o muestra el error del backend |
| 5 | La ficha de una noche se abre | clic en la primera noche, espera su título | no abre |
| 6 | El login del panel funciona | escribe la cuenta y entra | el login la rechaza o no aparece el menú |
| 7 | El resumen del panel carga | `/panel`, espera las tarjetas | no aparecen |
| 8 | La lista de pedidos carga | `/panel/pedidos` | no aparece la tabla |
| 9 | La consola del navegador está limpia | lee los errores `SEVERE` de todas las páginas | hay alguno (salvo el 401 esperado de `/api/auth/yo`) |

Cada una sale como **OK**, **LENTO** (funcionó pero pasó el umbral, 3000 ms por defecto), **FALLO** (con captura de pantalla) u **OMITIDO** (faltan credenciales o no hay noches publicadas).

## Requisitos

- JDK 21 o superior y Google Chrome instalado.
- Nada más: Selenium Manager consigue el `chromedriver` que corresponde al Chrome de la máquina.
- La web y el backend levantados (o la URL de donde estén desplegados).

## Cómo se ejecuta

Desde esta carpeta (`ProyectoIntegradorBackend/monitor`), con el Maven Wrapper del backend.

Una ronda y termina. El código de salida es 1 si algo falló, así que sirve para el Programador de tareas de Windows o para un CI:

```powershell
..\mvnw.cmd -q compile exec:java -Dexec.args="--api=http://localhost:8090"
```

Cada 5 minutos, hasta Ctrl+C:

```powershell
..\mvnw.cmd -q compile exec:java -Dexec.args="--api=http://localhost:8090 --cada=5"
```

Viendo el navegador mientras trabaja:

```powershell
..\mvnw.cmd -q compile exec:java -Dexec.args="--api=http://localhost:8090 --visible"
```

Para las comprobaciones del panel, la cuenta va **por variables de entorno** (nunca como argumento: quedaría en el historial de la consola). Usa una cuenta de dirección o gerencia:

```powershell
$env:MONITOR_EMAIL = "cuenta-del-panel@ejemplo.com"; $env:MONITOR_CLAVE = "su-contraseña"
```

### Opciones

| Argumento | Variable de entorno | Por defecto |
|---|---|---|
| `--web=` | `MONITOR_WEB` | `http://localhost:5173` |
| `--api=` | `MONITOR_API` | `http://localhost:8080` |
| `--cada=` (minutos, 0 = una ronda) | `MONITOR_CADA_MINUTOS` | `0` |
| `--umbral=` (ms para «lento») | `MONITOR_UMBRAL_MS` | `3000` |
| `--informes=` | `MONITOR_INFORMES` | `informes` |
| `--visible` | — | sin ventana (headless) |
| — | `MONITOR_EMAIL`, `MONITOR_CLAVE` | sin sesión: se omiten 6, 7 y 8 |

## Qué deja escrito

En `informes/` (fuera de git):

- `informe.html`: la última ronda y la **disponibilidad acumulada** de cada comprobación (porcentaje de rondas en que funcionó y tiempo medio).
- `historial.csv`: una fila por comprobación y ronda, separada por `;`. Se abre con Excel para hacer gráficas.
- `capturas/`: lo que se veía en el navegador en cada fallo.
