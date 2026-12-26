// What the server sends, written by LogApiTest: don't edit. UPDATE_FIXTURES=1 on that test renews it.
import type { LogPage } from '../api';
import type { Wire } from '../wire';

export const logPage = {"lines":[{"at":1798320664000002,"level":"ERROR","part":"io.konektis.ControlLoop","message":"A control cycle failed","details":"java.io.IOException: no answer\n\tat x"},{"at":1798320664000001,"level":"INFO","part":"io.konektis.Main","message":"EMS server starting","details":null}],"more":false} satisfies Wire<LogPage>;

export const logParts = ["io.konektis.ControlLoop","io.konektis.Main"] satisfies Wire<string[]>;
