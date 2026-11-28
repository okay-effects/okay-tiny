// javac: cannot infer type-variable(s) V
package okay.tiny;

import static okay.tiny.Shop.*;

/** A handler that makes an Optional of the part is not one for every type of result: it is put inside a program. */
class BoundaryHandlerOfOneType {
  Object x() {
    return Boundary.top().handler(Shop::trying);
  }
}
