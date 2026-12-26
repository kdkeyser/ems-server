// What the server sends, written by DashboardApiTest in the package dashboards: don't edit. UPDATE_FIXTURES=1 on that test renews it.
import type { Wire } from '../../wire';
import type { ChartData, Dashboard, Summary } from '../types';

export const list = [{"id":1,"name":"Winter","owner":"family","mine":true,"shared":true}] satisfies Wire<Summary[]>;

export const dashboard = {"id":1,"version":1,"owner":"family","mine":true,"name":"Winter","shared":true,"period":{"type":"relative","range":"today"},"charts":[{"id":2,"title":"Sun and house","wide":true,"period":{"type":"fixed","from":"2026-12-01","to":"2026-12-31"},"content":{"type":"over_time","measurements":["solar","house"],"calculation":"energy","step":"auto","style":"bars","stacked":false}},{"id":1,"title":"","wide":false,"period":null,"content":{"type":"heatmap","measurement":"solar","calculation":"average"}}]} satisfies Wire<Dashboard>;

export const overTime = {"type":"over_time","from":1768431600,"to":1768437000,"step":"hour","times":[1768431600,1768435200],"incomplete":[1768435200],"values":[[1500,null],[2750,null]]} satisfies Wire<ChartData>;

export const heatmap = {"type":"heatmap","values":[[null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null],[null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null],[null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null],[1500,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null],[null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null],[null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null],[null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null]]} satisfies Wire<ChartData>;
