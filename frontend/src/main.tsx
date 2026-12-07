import 'pretendard/dist/web/variable/pretendardvariable-dynamic-subset.css';
import '@fontsource/gowun-batang/700.css';
import '@fontsource/jetbrains-mono/400.css';
import '@fontsource/jetbrains-mono/700.css';
import './tokens.css';
import './service.css';
import './grid.css';
import { createRoot } from 'react-dom/client';
import { App, CaptureApp } from './App';
import { DetailPage } from './grid/DetailPage';
import { GridPage } from './grid/GridPage';

function page() {
  if (location.pathname === '/service') {
    if (!new URLSearchParams(location.search).has('capture')) return <App />;
    document.documentElement.dataset.capture = '';
    return <CaptureApp />;
  }
  return location.pathname === '/cell' ? <DetailPage /> : <GridPage />;
}

createRoot(document.getElementById('root')!).render(page());
