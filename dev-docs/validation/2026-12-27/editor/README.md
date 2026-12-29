# FinAI 2.0 · Confirmación de descarte del editor

27 de diciembre de 2026 · `wip/finai-2.0` · Base `1d29d68` · OnePlus NE2213 por ADB

## Hallazgo y corrección

En la ejecución anterior, la comprobación de visibilidad del título «¿Descartar los cambios?» falló justo después del toque de cierre. El fallo no se repitió en las seis ejecuciones iniciales del caso original ni en una sonda de 25 aperturas. El registro es compatible con una comprobación prematura de la ventana de confirmación, aunque no permite demostrar la causa exacta. No se observó pérdida del borrador.

La [prueba del editor](../../../../app/src/androidTest/java/com/gastos/di/AutomationUiTest.kt#L141) comprueba el botón de cierre, espera a que sean visibles el título y las dos opciones del diálogo y verifica que estén habilitadas. Después de cada respuesta espera a que desaparezca el aviso. El límite de espera de cada transición es de cinco segundos. No hay pausas fijas ni reintentos del toque.

La prueba fuerza un error de validación y cambia el nombre. Comprueba el borrador al continuar editando y tras recrear la actividad. Abre otra vez el aviso, descarta el cambio y verifica el regreso a la lista. El cambio está limitado a la instrumentación.

## Resultados

| Grupo | Resultado |
|---|---:|
| Editor corregido, nueve procesos individuales y un pase dentro de la batería | 10 de 10 |
| Grupo de interfaz, incluido el caso anterior | 40 de 40 |
| Métodos del móvil, incluida la interfaz y las 15 pruebas opcionales | 174 de 174 |
| Controles adicionales de pantalla, widgets, planificación y libro | 12 de 12 |
| Pruebas unitarias de Android | 1.499 de 1.499 |
| Worker y facturación | 176 de 176 y 7 de 7 |
| Lint en debug y release, 12 módulos por variante | 0 incidencias |

La compilación con avisos de Kotlin tratados como errores, R8, el control adicional del trimestre y la comprobación de tipos del Worker pasaron. El recuento del móvil incluye cada método una sola vez. Las repeticiones del editor no incrementan el total.

## Datos y servicios

- Se validó la titularidad y el destino del libro privado QA. Las ocho hojas conservaron las mismas mediciones y cero errores de celda al finalizar. Se verificaron la escritura, relectura, sincronización, recuperación y migración.
- Dos copias temporales del libro permitieron verificar Personal y Negocio con gastos, ingresos, artículos, presupuestos e historiales distintos. El libro QA conservó su versión durante esa comprobación. Se rechazaron las escrituras y restauraciones cruzadas, incluso con la contraseña válida de la copia ajena.
- El recorrido integrado completó 24 pasos. Se recuperaron los datos, los enlaces y las fotografías desde Drive. La contraseña incorrecta y el archivo truncado no produjeron cambios. La suscripción de prueba ya estaba activa y no se hizo otra compra.
- Desde Inicio, sin clave ni suscripción, el asistente devolvió 9,40 € en las dos preguntas de gasto mensual y 3,35 € en banana.
- Se usaron datos sintéticos y un único móvil, con operaciones sucesivas. Al terminar se retiró la instalación temporal y se verificó la vuelta de FinAI Dev a Personal · VES.

[Resultados por método y mediciones](resultados.json)
