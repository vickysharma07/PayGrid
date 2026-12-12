export interface PayGridOptions {
  key: string;
  paymentSessionId: string;
  checkoutUrl?: string;
  onResult?: (result: { type: 'paygrid:result'; paymentId: string; status: string }) => void;
  onClose?: () => void;
}
declare global {
  class PayGrid {
    constructor(options: PayGridOptions);
    open(): { close(): void };
  }
}
