import app from '@system.app';

export default {
    data: {
        msg: 'Merhaba Emir!'
    },
    onSwipe(e) {
        if (e.direction === 'right') {
            app.terminate();
        }
    }
};
