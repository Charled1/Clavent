(() => {
  const options = {
    layout: { background: { type: 'solid', color: '#151517' }, textColor: '#a1a1aa' },
    grid: { vertLines: { color: '#232324' }, horzLines: { color: '#232324' } },
    rightPriceScale: { borderColor: '#353638' },
    timeScale: { borderColor: '#353638', timeVisible: true, secondsVisible: false },
    crosshair: { mode: LightweightCharts.CrosshairMode.Normal },
  };
  const chart = LightweightCharts.createChart(document.getElementById('chart'), options);
  const rsiChart = LightweightCharts.createChart(document.getElementById('rsi'), options);
  const macdChart = LightweightCharts.createChart(document.getElementById('macd'), options);
  const candles = chart.addCandlestickSeries({ upColor: '#34d399', downColor: '#f87171', borderVisible: false, wickUpColor: '#34d399', wickDownColor: '#f87171' });
  const rsi = rsiChart.addLineSeries({ color: '#e08a6c', lineWidth: 2, priceFormat: { type: 'price', precision: 2, minMove: 0.01 } });
  const macd = macdChart.addLineSeries({ color: '#60a5fa', lineWidth: 2, priceFormat: { type: 'price', precision: 4, minMove: 0.0001 } });
  const drawingSeries = [];
  const priceLines = [];

  function clearOverlays() {
    while (drawingSeries.length) chart.removeSeries(drawingSeries.pop());
    while (priceLines.length) candles.removePriceLine(priceLines.pop());
  }

  function points(values, field) {
    return values.map((value, index) => value == null ? null : ({ time: values.time ? values.time[index] : window.__times[index], [field]: value })).filter(Boolean);
  }

  function render(payload) {
    const data = payload.candles.map(c => ({ time: c.time, open: c.open, high: c.high, low: c.low, close: c.close }));
    window.__times = data.map(c => c.time);
    candles.setData(data);
    rsi.setData(points(payload.rsi, 'value'));
    macd.setData(points(payload.macd, 'value'));
    clearOverlays();

    payload.lines.forEach(line => {
      const color = line.kind === 'stop' ? '#f87171' : line.kind === 'tp' ? '#34d399' : '#e08a6c';
      priceLines.push(candles.createPriceLine({ price: line.price, color, lineWidth: 1, lineStyle: LightweightCharts.LineStyle.Dashed, axisLabelVisible: true, title: `${line.positionKind} ${line.kind}` }));
    });

    payload.drawings.forEach(drawing => {
      if (drawing.type === 'TREND_LINE' && drawing.points.length >= 2) {
        const series = chart.addLineSeries({ color: '#fbbf24', lineWidth: 2, priceLineVisible: false, lastValueVisible: false });
        series.setData(drawing.points.map(p => ({ time: p.time, value: p.price })));
        drawingSeries.push(series);
      } else if (drawing.type === 'LEVEL' && drawing.points.length) {
        priceLines.push(candles.createPriceLine({ price: drawing.points[drawing.points.length - 1].price, color: '#fbbf24', lineWidth: 1, title: drawing.label || 'Level' }));
      } else if (drawing.type === 'ZONE' && drawing.points.length >= 2) {
        const first = drawing.points[0].price;
        const last = drawing.points[drawing.points.length - 1].price;
        priceLines.push(candles.createPriceLine({ price: first, color: '#fbbf24', lineWidth: 1, lineStyle: LightweightCharts.LineStyle.Dotted, title: drawing.label || 'Zone' }));
        priceLines.push(candles.createPriceLine({ price: last, color: '#fbbf24', lineWidth: 1, lineStyle: LightweightCharts.LineStyle.Dotted, title: drawing.label || 'Zone' }));
      }
    });

    chart.timeScale().fitContent();
    rsiChart.timeScale().fitContent();
    macdChart.timeScale().fitContent();
    document.getElementById('status').textContent = payload.caption || 'RSI · MACD';
  }

  function resize() {
    chart.applyOptions({ width: document.body.clientWidth, height: document.body.clientHeight * 0.58 });
    rsiChart.applyOptions({ width: document.body.clientWidth, height: document.body.clientHeight * 0.16 });
    macdChart.applyOptions({ width: document.body.clientWidth, height: document.body.clientHeight * 0.16 });
  }
  window.addEventListener('resize', resize);
  resize();
  window.render = render;
})();
